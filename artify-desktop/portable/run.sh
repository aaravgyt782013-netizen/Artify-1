#!/usr/bin/env bash
# Aaravune portable launcher — requires Java 17+ (java on PATH)
cd "$(dirname "$0")"
exec java -Xmx512m -cp "lib/*" com.artify.desktop.MainKt "$@"
