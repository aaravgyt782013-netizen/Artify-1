@echo off
rem Aaravune portable launcher - requires Java 17+ (java on PATH)
cd /d "%~dp0"
java -Xmx512m -cp "lib\*" com.artify.desktop.MainKt %*
