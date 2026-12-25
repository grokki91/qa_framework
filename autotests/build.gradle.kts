import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm") version "2.4.21"
    id("com.google.protobuf") version "0.10.1"
}

dependencies {
    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("io.rest-assured:rest-assured:7.0.1")
    testImplementation("io.rest-assured:json-path:7.0.1")
    testImplementation("io.rest-assured:xml-path:7.0.1")
    testImplementation("org.assertj:assertj-core:3.27.7")
    testImplementation("com.fasterxml.jackson.core:jackson-databind:2.21.9")
    testImplementation("org.apache.kafka:kafka-clients:4.4.0")
    testImplementation("com.rabbitmq:amqp-client:5.27.1")
    testImplementation("io.grpc:grpc-stub:1.84.1")
    testImplementation("io.grpc:grpc-protobuf:1.84.1")
    testImplementation("com.google.protobuf:protobuf-java:4.36.2")
    testImplementation("org.awaitility:awaitility:4.4.1")
    testRuntimeOnly("io.grpc:grpc-netty-shaded:1.84.1")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testRuntimeOnly("org.slf4j:slf4j-nop:2.0.17")
}

// Клиент склада создаётся из того же контракта, по которому работает сервер
sourceSets.test {
    proto { srcDir("../backend/shop/src/main/proto") }
}

protobuf {
    protoc { artifact = "com.google.protobuf:protoc:4.36.2" }
    plugins {
        create("grpc") { artifact = "io.grpc:protoc-gen-grpc-java:1.84.1" }
    }
    generateProtoTasks {
        all().configureEach { plugins { create("grpc") { option("@generated=omit") } } }
    }
}

// Проект собирается любой Java от 17 и новее
kotlin {
    compilerOptions.jvmTarget = JvmTarget.JVM_17
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

tasks.test {
    useJUnitPlatform()

    // Код тестов не менялся, но магазин снаружи мог измениться: каждый запуск должен быть настоящим
    outputs.upToDateWhen { false }

    testLogging {
        events("passed", "failed", "skipped")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
