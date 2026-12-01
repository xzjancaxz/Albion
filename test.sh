#!/usr/bin/env bash
# Batería de pruebas automáticas (sin JUnit, sin emulador, sin Gradle).
#
#   bash test.sh            compila la app y ejecuta las pruebas
#   bash test.sh --reuse    reutiliza out/ y gen/ ya compilados (lo usa build.sh)
#
# Cubre lo que se puede comprobar sin un dispositivo: lógica pura (importes,
# calidades), los datos empaquetados (catálogo), la paridad de idiomas, el
# formato del registro de cambios y el manifiesto.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$ROOT"

ANDROID_HOME="${ANDROID_HOME:-$HOME/android-sdk}"
JAR="${ANDROID_JAR:-$ANDROID_HOME/platforms/android-36/android.jar}"
if [ ! -f "$JAR" ]; then
  for candidate in $(ls -1d "$ANDROID_HOME"/platforms/android-*/android.jar 2>/dev/null | sort -V -r); do
    [ -f "$candidate" ] && JAR="$candidate" && break
  done
fi
[ -f "$JAR" ] || JAR="$HOME/android.jar"
MAIN=com.dsh.albiontracker.tests.TestMain

# SA4-07: --reuse ya no da la caché por buena solo por existir. out/.compiled
# lo escribe compile.sh al terminar; si algo de src/ o res/ (o el manifiesto)
# es más nuevo, la caché es de una revisión anterior y se recompila.
STAMP="out/.compiled"
REUSE_OK=false
if [ "${1:-}" = "--reuse" ] && [ -d out ] && [ -d gen ] && [ -f "$STAMP" ]; then
  NEWER=$(find src res AndroidManifest.xml -newer "$STAMP" 2>/dev/null | head -1 || true)
  if [ -z "$NEWER" ]; then
    REUSE_OK=true
  fi
fi
if [ "$REUSE_OK" != "true" ]; then
  echo "[tests] out/ no está al día: compilando la app primero…"
  bash compile.sh
fi

rm -rf tests-out
mkdir -p tests-out

echo "[tests] javac de las pruebas"
# Las clases Kotlin (Fase 3) las produce Gradle, no javac.
KOTLIN_OUT="$ROOT/app/build/intermediates/built_in_kotlinc/release/compileReleaseKotlin/classes"
CP_TESTS="out"
# Bibliotecas que el arnes necesita en tiempo de ejecucion: AndroidX y Kotlin.
for j in "$ROOT"/libs/*.jar; do
  [ -e "$j" ] && CP_TESTS="$CP_TESTS:$j"
done
if [ -d "$KOTLIN_OUT" ]; then
  CP_TESTS="$CP_TESTS:$KOTLIN_OUT"
else
  echo "[tests] aviso: sin clases Kotlin; ejecuta antes: bash gradle.sh"
fi
find tests -name '*.java' | sort > .test-sources.txt
javac -source 8 -target 8 -bootclasspath "$JAR" -encoding UTF-8 \
  -Xlint:all,-options -cp "$CP_TESTS" -d tests-out @.test-sources.txt

echo "[tests] ejecutando"
RUNTIME_CP="tests-out:out:$JAR:$KOTLIN_OUT"
for j in "$ROOT"/libs/*.jar; do
  [ -e "$j" ] && RUNTIME_CP="$RUNTIME_CP:$j"
done
java -cp "$RUNTIME_CP" "$MAIN"
