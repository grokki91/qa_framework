import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm") version "2.4.21"
}

dependencies {
    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("io.rest-assured:rest-assured:7.0.1")
    testImplementation("io.rest-assured:json-path:7.0.1")
    testImplementation("io.rest-assured:xml-path:7.0.1")
    testImplementation("org.assertj:assertj-core:3.27.7")
    testImplementation("com.fasterxml.jackson.core:jackson-databind:2.21.9")
    testImplementation("org.awaitility:awaitility:4.4.1")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testRuntimeOnly("org.slf4j:slf4j-nop:2.0.17")
}

// Проект собирается любой Java от 17 и новее
kotlin {
    compilerOptions.jvmTarget = JvmTarget.JVM_17
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

// Агенты CI бывают разными. TestLab сообщает номер прогона, и каждый прогон идёт на «другом компьютере»:
// в своём часовом поясе и со своим порядком тестов. Первый прогон и обычный запуск — ноутбук автора.
// Чинить нужно тесты, а не этот файл. Попробовать самому: LAB_STEP=3 ./gradlew test
val step = System.getenv("LAB_STEP")?.toInt() ?: 1
val zones = listOf("Europe/Moscow", "UTC", "Asia/Vladivostok", "America/Los_Angeles", "Pacific/Kiritimati")

tasks.test {
    useJUnitPlatform()

    systemProperty("user.timezone", zones[(step - 1) % zones.size])
    systemProperty(
        "junit.jupiter.testmethod.order.default",
        if (step == 1) "org.junit.jupiter.api.MethodOrderer\$MethodName" else "org.junit.jupiter.api.MethodOrderer\$Random",
    )
    systemProperty("junit.jupiter.execution.order.random.seed", step)

    // Код тестов не менялся, но магазин снаружи мог измениться: каждый запуск должен быть настоящим
    outputs.upToDateWhen { false }

    testLogging {
        events("passed", "failed", "skipped")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
