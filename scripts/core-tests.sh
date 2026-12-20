#!/usr/bin/env bash
# Core unit tests with nothing but a JDK and curl: no Gradle, no Android SDK.
# The Kotlin compiler and JUnit are downloaded once into $CORE_TESTS_CACHE.
set -euo pipefail
cd "$(dirname "$0")/.."

for tool in java jar curl sha256sum; do
  command -v "$tool" >/dev/null || { echo "$tool is required" >&2; exit 1; }
done

CACHE="${CORE_TESTS_CACHE:-${TMPDIR:-/tmp}/patchbrush-core-tests}"
mkdir -p "$CACHE"

fetch() { # url file sha256
  if [ ! -f "$CACHE/$2" ]; then
    echo "== Downloading $2"
    curl -sSfL --retry 4 -o "$CACHE/$2.part" "$1"
    echo "$3  $CACHE/$2.part" | sha256sum --check --quiet
    mv "$CACHE/$2.part" "$CACHE/$2"
  fi
}
MAVEN=https://repo1.maven.org/maven2
fetch https://github.com/JetBrains/kotlin/releases/download/v2.2.10/kotlin-compiler-2.2.10.zip \
  kotlin-compiler-2.2.10.zip 302d1d8e671e5c3207e6ed62ff11fb555462a628e22a1158254dcaaf7e7394bc
fetch $MAVEN/junit/junit/4.13.2/junit-4.13.2.jar \
  junit-4.13.2.jar 8e495b634469d64fb8acfa3495a065cbacc8a0fff55ce1e31007be4c16dc57d3
fetch $MAVEN/org/hamcrest/hamcrest-core/1.3/hamcrest-core-1.3.jar \
  hamcrest-core-1.3.jar 66fdef91e9739348df7a096aa384a5685f4e875584cce89386a7a47251c4d8e9

KOTLIN="$CACHE/kotlin-2.2.10/kotlinc"
if [ ! -d "$KOTLIN" ]; then
  echo "== Unpacking the Kotlin compiler"
  UNPACK="$(mktemp -d "$CACHE/unpack.XXXXXX")"
  (cd "$UNPACK" && jar xf "$CACHE/kotlin-compiler-2.2.10.zip")
  mv "$UNPACK" "$CACHE/kotlin-2.2.10"
fi

OUT="$(mktemp -d "$CACHE/classes.XXXXXX")"
trap 'rm -rf "$OUT"' EXIT
JUNIT="$CACHE/junit-4.13.2.jar:$CACHE/hamcrest-core-1.3.jar"

echo "== Compiling core"
java -cp "$KOTLIN/lib/kotlin-compiler.jar" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -kotlin-home "$KOTLIN" -no-reflect -jvm-target 17 -cp "$JUNIT" -d "$OUT" \
  core/src/main/kotlin core/src/test/kotlin

echo "== Running core tests"
CLASSES="$(cd "$OUT" && find . -name '*Test.class' | sed 's|^\./||; s|\.class$||; s|/|.|g' | sort)"
[ -n "$CLASSES" ] || { echo "No test classes found" >&2; exit 1; }
# shellcheck disable=SC2086
java -cp "$OUT:core/src/test/resources:$JUNIT:$KOTLIN/lib/kotlin-stdlib.jar" org.junit.runner.JUnitCore $CLASSES
