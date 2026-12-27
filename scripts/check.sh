#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

command -v java >/dev/null || { echo "Java 17 or newer is required, and Java 21 for the app tests" >&2; exit 1; }
[ -x ./gradlew ] && [ -f gradle/wrapper/gradle-wrapper.jar ] || { echo "The Gradle wrapper is missing or not executable" >&2; exit 1; }
[ -d "${ANDROID_HOME:-}" ] || { echo "ANDROID_HOME must point to an Android SDK" >&2; exit 1; }

echo "== Core unit tests"
./gradlew :core:test
echo "== Shared UI tests and the desktop build"
./gradlew :ui:jvmTest :desktop:compileKotlin
echo "== App JVM unit tests"
./gradlew :app:testDebugUnitTest
echo "== Android lint"
./gradlew :app:lintDebug
echo "== All checks passed"
