# syntax=docker/dockerfile:1
# Не alpine: генератору кода gRPC нужна glibc
FROM gradle:9.9.4-jdk21 AS build
WORKDIR /src
COPY . .
RUN --mount=type=cache,target=/home/gradle/.gradle,sharing=locked \
    gradle --no-daemon :shop:bootJar :delivery:bootJar :trainer:bootJar

FROM eclipse-temurin:21-jre-alpine AS runtime
RUN adduser -D -u 1001 app
USER app
WORKDIR /app
ENV JAVA_TOOL_OPTIONS="-Xmx256m -XX:+UseSerialGC -XX:TieredStopAtLevel=1"
ENTRYPOINT ["java", "-jar", "app.jar"]

FROM runtime AS shop
COPY --from=build /src/shop/build/libs/shop-0.1.0.jar app.jar
EXPOSE 8080 9090

FROM runtime AS delivery
COPY --from=build /src/delivery/build/libs/delivery-0.1.0.jar app.jar
EXPOSE 8082

FROM runtime AS trainer
COPY --from=build /src/trainer/build/libs/trainer-0.1.0.jar app.jar
EXPOSE 8090
