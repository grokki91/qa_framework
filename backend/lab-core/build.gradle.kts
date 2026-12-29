plugins {
    `java-library`
}

dependencies {
    api("org.springframework.boot:spring-boot-starter-jdbc")
    api("org.springframework.boot:spring-boot-starter-data-redis")

    api("io.micrometer:micrometer-observation")

    // Нужны только сервисам, которые обмениваются сообщениями; тренажёр обходится без Kafka
    compileOnly("org.springframework.boot:spring-boot-starter-kafka")
    compileOnly("org.springframework.boot:spring-boot-starter-webmvc")
}
