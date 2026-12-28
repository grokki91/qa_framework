# QA-полигон

Учебный маркетплейс, на котором можно прокачать тестирование. Внутри три части:

- **Стенд** — магазин и служба доставки со спецификацией. Магазин отвечает по REST, GraphQL, SOAP, gRPC, SSE и WebSocket, а с доставкой общается через Kafka и RabbitMQ. Связь между сервисами можно оборвать или замедлить. Работать со стендом можно из Postman, Swagger, GraphiQL, консолей брокеров, SQL-клиента и своих автотестов.
- **Приложение для Android** — работает с тем же магазином, тренировка на эмуляторе или телефоне.
- **Тренажёр** — веб-интерфейс, который включает на стенде дефекты, даёт задания и проверяет результат.

> [!WARNING]
> Стенд намеренно уязвим. Порты открыты только на вашем компьютере. Не публикуйте стенд в сеть.

## Запуск

Нужен Docker с Compose. Стенд занимает около 1,5 ГБ памяти.

```bash
docker compose up -d --build --wait
```

Откройте <http://localhost:3000>. Первая сборка скачивает зависимости и занимает несколько минут.

| Что | Адрес |
|---|---|
| Тренажёр | <http://localhost:3000> |
| REST API магазина | `http://localhost:8080/api/v1`, [Swagger](http://localhost:8080/swagger-ui.html) |
| GraphQL | `http://localhost:8080/graphql`, [редактор](http://localhost:8080/graphiql) |
| SOAP | `http://localhost:8080/ws`, [WSDL](http://localhost:8080/ws/billing.wsdl) |
| gRPC | `localhost:9090`, без TLS, рефлексия включена |
| SSE | `http://localhost:8080/api/v1/orders/{id}/events`, статусы заказа |
| WebSocket | `ws://localhost:8080/chat`, чат с поддержкой |
| REST API доставки | `http://localhost:8082/api/v1`, [Swagger](http://localhost:8082/swagger-ui.html) |
| Kafka | `127.0.0.1:9092`, [консоль](http://localhost:8088) |
| RabbitMQ | `localhost:5672`, [консоль](http://localhost:15672), логин и пароль `qa` |
| PostgreSQL | `localhost:5433`, база, логин и пароль `shop` |
| Toxiproxy | `http://localhost:8474`, обрывы и задержки между сервисами |

Если порт занят, скопируйте `.env.example` в `.env` и поменяйте номер.

Остановить стенд (прогресс сохранится):

```bash
docker compose down
```

Удалить вместе с прогрессом:

```bash
docker compose down -v
```

## Как тренироваться

**Задания.** 58 заданий от новичка до эксперта. Раздел REST: пагинация, купоны, утечки в ошибках, чужие заказы, сессии, гонки, идемпотентность. Раздел Kafka и RabbitMQ: повторы, порядок событий, маршрутизация, ядовитые сообщения, очереди недоставленных, поддельные сообщения. Раздел SOAP, gRPC и GraphQL: курсоры, обход прав через граф, глубина запросов, N+1, возвраты денег, резервы и потоки. Раздел WebSocket, SSE и сквозных сценариев: обрывы связи, чат, путь заказа через все системы. Раздел нагрузки, хаоса и контрактов: час пик, долгий прогон, отказ соседнего сервиса, обрыв Kafka, схемы событий и Pact. Раздел безопасности: поддельные токены, перебор паролей, инъекции в SQL и XML, XSS, SSRF, чужие файлы и ссылки. Раздел Android: подгрузка списка, работа без связи, ссылки, поворот экрана, двойное нажатие, смена пользователя. Нужны баллы — не открывайте подсказки.

**Слепая охота.** Тренажёр прячет от 1 до 5 случайных дефектов. Вы сравниваете поведение со спецификацией и называете нарушенные требования.

**Проверка автотестов.** Ваши тесты запускаются на исправной версии и на 82 сломанных. Видно, какие дефекты они ловят, а какие пропускают.

**Экзамен.** Два часа, две части, без подсказок. Сначала вы ищете 5 спрятанных дефектов из разных разделов, потом тренажёр проверяет ваши автотесты на 10 случайных. Для сдачи нужно 70 баллов из 100.

**Свободный режим.** На странице «Дефекты» можно включить любой дефект вручную. Там спойлеры.

Учётные записи, купоны и тестовые карты — в тренажёре на странице «Стенд».

## Путь заказа

```mermaid
flowchart LR
    buyer([Покупатель]) -- REST --> shop[Магазин]
    supplier([Поставщик, это вы]) -- "Kafka: suppliers.deliveries" --> shop
    shop -- "Kafka: shop.orders" --> delivery[Доставка]
    delivery -- "RabbitMQ: notifications" --> mail[Письма и SMS]
    delivery -- "RabbitMQ: courier.tasks" --> courier([Курьер, это вы])
    courier -- "RabbitMQ: courier.results" --> delivery
    delivery -- "Kafka: delivery.events" --> shop
```

## Свои автотесты

В папке `autotests` лежит стартовый проект: Kotlin, JUnit, REST Assured, клиенты Kafka, RabbitMQ и gRPC. Нужна Java 17 или новее. Он намеренно почти ничего не ловит, дальше ваш ход.

Запустить тесты на стенде (все команды — из папки `autotests`):

```bash
./gradlew test
```

Проверить, какие дефекты они ловят:

```bash
java ../tools/TestLab.java -- ./gradlew test
```

Полный прогон запускает тесты 84 раза. Чтобы проверить один раздел, добавьте `--section rest`, `--section messaging`, `--section protocols`, `--section realtime`, `--section resilience` или `--section security`. Дефекты приложения в полный прогон не входят:

```bash
java ../tools/TestLab.java --section messaging -- ./gradlew test
```

После `--` подойдёт любая команда, которая при упавшем тесте завершается с ненулевым кодом: `pytest`, `npx playwright test`, `newman run ...`, `k6 run ...`.

Вторую часть экзамена запускает параметр `--exam`:

```bash
java ../tools/TestLab.java --exam -- ./gradlew test
```

Для Postman импортируйте `postman/qa-polygon.postman_collection.json` и начните с запроса «Войти: покупатель».

## Нагрузка, хаос и контракты

Стартовый сценарий для k6 лежит в папке `load`. Устанавливать k6 не нужно, запуск — из корня проекта:

```bash
docker compose run --rm k6 run catalog.js
```

Связи между сервисами идут через [Toxiproxy](https://github.com/Shopify/toxiproxy): `delivery` (магазин → доставка), `kafka` (магазин → Kafka), `rabbitmq` (доставка → RabbitMQ). Например, замедлить доставку на 5 секунд:

```bash
curl -X POST http://localhost:8474/proxies/delivery/toxics -d '{"type": "latency", "attributes": {"latency": 5000}}'
```

Починить всё сразу:

```bash
curl -X POST http://localhost:8474/reset
```

То же самое умеют папка «Хаос» в Postman и `Chaos.kt` в стартовом проекте. Схема событий и Pact-контракт описаны в [contracts](contracts/README.md).

## Приложение для Android

Нужны запущенный стенд, Android SDK и эмулятор. Проще всего открыть папку `android` в Android Studio. Из командной строки (все команды — из папки `android`):

```bash
./gradlew installDebug
```

Готовый APK лежит в артефактах каждой сборки GitHub Actions. С эмулятора приложение видит магазин по адресу `http://10.0.2.2:8080`. Для телефона по USB соберите его с другим адресом:

```bash
adb reverse tcp:8080 tcp:8080
```

```bash
./gradlew installDebug -PshopUrl=http://localhost:8080
```

Стартовые тесты на Espresso лежат в `app/src/androidTest`. Проверить, какие дефекты приложения они ловят:

```bash
java ../tools/TestLab.java --section mobile -- ./gradlew connectedDebugAndroidTest
```

Для Appium у всех элементов есть `resource-id`, пакет — `qa.polygon.app`.

## Устройство

```
backend/shop       магазин, который тестируем: REST, GraphQL, SOAP, gRPC, SSE, WebSocket
backend/delivery   доставка, уведомления, курьеры
backend/trainer    задания, охота, проверка автотестов, экзамен
backend/lab-core   список дефектов и связь сервисов с тренажёром
web                интерфейс тренажёра
android            приложение покупателя и стартовые тесты к нему
autotests          стартовый проект для ваших тестов
contracts          схема событий и Pact-контракт доставки
load               стартовый сценарий для k6
tools              TestLab: прогон ваших тестов по вариантам
postman            коллекция запросов
e2e                решает все задания на живом стенде (спойлеры)
```

Как добавить дефект или задание, описано в [docs/development.md](docs/development.md).

## Спойлеры

Ответы лежат в `backend/trainer/src/main/resources/lab`, `backend/shop/src/test`, `backend/delivery/src/test`, `android/app/src/test` и `e2e`. Не заглядывайте туда раньше времени.

## Этапы

Все семь этапов готовы.

1. **Основа:** REST, авторизация, механизм дефектов
2. **Очереди:** Kafka и RabbitMQ
3. **Протоколы:** SOAP, gRPC, GraphQL
4. **Живые соединения:** WebSocket, SSE и сквозные сценарии
5. **Безопасность:** токены, инъекции, доступ к чужим данным
6. **Android:** приложение покупателя и функциональные дефекты
7. **Надёжность:** нагрузка, хаос-тесты, контрактные тесты, экзамен
