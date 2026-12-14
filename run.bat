@echo off
cd /d %~dp0
call mvn -q -B -DskipTests package || exit /b 1
java -jar target\med-navigator-0.1.0.jar
