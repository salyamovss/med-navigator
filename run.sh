#!/usr/bin/env sh
# Сборка и запуск одной командой. Нужна Java 17+ и Maven 3.9+.
set -e
cd "$(dirname "$0")"
mvn -q -B -DskipTests package
java -jar target/med-navigator-0.1.0.jar
