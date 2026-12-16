# Сборка: Maven собирает jar (тесты прогоняются отдельно, mvn test)
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
RUN mvn -q -B -DskipTests package

# Запуск: только Java 17 и готовый jar
FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /app/target/med-navigator-0.1.0.jar app.jar
# Хостинг передаёт порт в PORT (по умолчанию 8080). Файлы данных — во временной папке контейнера.
ENV PORT=8080 \
    MEDNAV_DATA_DIR=/tmp/mednav-data \
    OLLAMA_ENABLED=false \
    JAVA_OPTS="-XX:MaxRAMPercentage=70 -XX:+UseSerialGC -Xss512k"
EXPOSE 8080
CMD ["sh", "-c", "java $JAVA_OPTS -jar app.jar --mednav.data-dir=$MEDNAV_DATA_DIR"]
