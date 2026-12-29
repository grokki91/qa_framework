import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Проверяет ваши автотесты: запускает их на исправной версии магазина и на версиях с дефектами.
 *
 * <pre>
 * java tools/TestLab.java [--challenge id | --section раздел | --exam] [--trainer url] [--verbose] -- команда запуска тестов
 * </pre>
 *
 * Тесты считаются упавшими, если команда завершилась с ненулевым кодом.
 * Номер прогона лежит в переменной окружения LAB_STEP.
 * Код возврата самой программы: 0 — пойманы все дефекты, 1 — кто-то выжил, 2 — прогон не состоялся.
 */
public class TestLab {

    private static final String USAGE = """
            Использование:
              java TestLab.java [параметры] -- команда запуска тестов

            Параметры:
              --challenge id   проверить решение одного задания
              --section имя    проверить один раздел: rest, messaging, protocols, realtime,
                               resilience, security, database, observability или mobile
              --exam           вторая часть экзамена, который начат в тренажёре
              --trainer url    адрес тренажёра, по умолчанию http://localhost:3000
              --verbose        показывать вывод тестов для каждого варианта

            Примеры:
              java ../tools/TestLab.java -- ./gradlew test
              java ../tools/TestLab.java --challenge lost-kopeck -- pytest
            """;

    private final HttpClient http = HttpClient.newHttpClient();
    private final String trainer;
    private final boolean verbose;
    private final List<String> command;

    private volatile Process current;
    private volatile String activeRun;

    TestLab(String trainer, boolean verbose, List<String> command) {
        this.trainer = trainer.replaceAll("/+$", "");
        this.verbose = verbose;
        this.command = command;
    }

    public static void main(String[] args) throws InterruptedException {
        String trainer = "http://localhost:3000";
        String query = "";
        boolean verbose = false;
        List<String> command = List.of();

        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--challenge" -> query = "?challenge=" + encode(value(args, ++i));
                case "--section" -> query = "?section=" + encode(value(args, ++i).toUpperCase());
                case "--exam" -> query = "?exam=true";
                case "--trainer" -> trainer = value(args, ++i);
                case "--verbose" -> verbose = true;
                case "--" -> {
                    command = Arrays.asList(args).subList(i + 1, args.length);
                    i = args.length;
                }
                default -> fail("Неизвестный параметр: " + args[i] + "\n\n" + USAGE);
            }
        }
        if (command.isEmpty()) fail(USAGE);

        try {
            System.exit(new TestLab(trainer, verbose, command).run(query));
        } catch (IOException e) {
            fail(e.getMessage() == null ? "Тренажёр " + trainer + " не отвечает. Стенд запущен?" : e.getMessage());
        }
    }

    private int run(String query) throws IOException, InterruptedException {
        String id = post("/start" + query).split(" ")[0];
        activeRun = id;
        Runtime.getRuntime().addShutdownHook(new Thread(this::abort));

        String step;
        while (!(step = post("/" + id + "/next")).equals("DONE")) {
            String[] parts = step.split("\\|", 4);
            boolean baseline = parts[3].startsWith("Исправная");
            System.out.printf("[%s/%s] %s ... ", parts[1], parts[2], parts[3]);
            System.out.flush();

            long startedAt = System.nanoTime();
            int exitCode = execute(baseline, parts[1]);
            long seconds = (System.nanoTime() - startedAt) / 1_000_000_000;
            String verdict = baseline
                    ? (exitCode == 0 ? "тесты зелёные" : "тесты упали")
                    : (exitCode == 0 ? "ВЫЖИЛ" : "пойман");
            System.out.printf("%s (%d с)%n", verdict, seconds);

            post("/" + id + "/result?exitCode=" + exitCode);
        }
        activeRun = null;

        String report = send("GET", "/" + id + "/report");
        System.out.println();
        System.out.println(report);
        if (report.startsWith("Тесты")) return 2;
        return report.startsWith("Пойманы все") ? 0 : 1;
    }

    /** Вывод исправной версии показывается, только если тесты на ней упали: это нужно чинить в первую очередь. */
    private int execute(boolean baseline, String step) throws IOException, InterruptedException {
        ProcessBuilder builder = new ProcessBuilder(platformCommand()).redirectErrorStream(true);
        builder.environment().put("LAB_STEP", step);
        if (verbose) builder.inheritIO();
        current = builder.start();
        String output = verbose ? "" : new String(current.getInputStream().readAllBytes());
        int exitCode = current.waitFor();
        if (baseline && exitCode != 0 && !verbose) System.out.printf("%n%n%s%n", output);
        return exitCode;
    }

    private List<String> platformCommand() {
        if (!System.getProperty("os.name").startsWith("Windows")) return command;
        List<String> result = new ArrayList<>(List.of("cmd", "/c", command.get(0).replace('/', '\\')));
        result.addAll(command.subList(1, command.size()));
        return result;
    }

    /** При Ctrl+C возвращает магазин в исправное состояние. */
    private void abort() {
        String run = activeRun;
        if (run == null) return;
        if (current != null) current.destroy();
        try {
            post("/" + run + "/abort");
        } catch (IOException | InterruptedException ignored) {
            // Тренажёр уже недоступен, исправлять нечего
        }
    }

    private String post(String path) throws IOException, InterruptedException {
        return send("POST", path);
    }

    private String send(String method, String path) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(trainer + "/api/runner" + path))
                .method(method, HttpRequest.BodyPublishers.noBody()).build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() >= 400) {
            throw new IOException("Тренажёр ответил " + response.statusCode() + ": " + response.body());
        }
        return response.body().trim();
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String value(String[] args, int index) {
        if (index >= args.length) fail(USAGE);
        return args[index];
    }

    private static void fail(String message) {
        System.err.println(message);
        System.exit(2);
    }
}
