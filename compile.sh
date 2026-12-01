#!/usr/bin/env bash
# Paso de compilación compartido: recursos (aapt → R.java) y javac.
#
# Lo usan build.sh (APK completo) y test.sh (pruebas sin firmar), para que la
# lista de fuentes y las banderas de javac estén en un solo sitio.
#
# Salida: out/ (clases), gen/ (R.java) y dist/albion-trading-unsigned.apk.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$ROOT"

# Modernización: se compila contra la plataforma más nueva instalada (36).
# $HOME/android.jar se queda como último respaldo para entornos antiguos.
ANDROID_HOME="${ANDROID_HOME:-$HOME/android-sdk}"
JAR="${ANDROID_JAR:-$ANDROID_HOME/platforms/android-36/android.jar}"
if [ ! -f "$JAR" ]; then
  for candidate in $(ls -1d "$ANDROID_HOME"/platforms/android-*/android.jar 2>/dev/null | sort -V -r); do
    [ -f "$candidate" ] && JAR="$candidate" && break
  done
fi
[ -f "$JAR" ] || JAR="$HOME/android.jar"
# AndroidX (Fase 2): RecyclerView y sus dependencias, copiadas de la caché de
# Gradle a libs/ para que el camino manual siga compilando.
LIBS="$ROOT/libs"
# En el dispositivo se usa el framework-res del sistema; en CI no existe y
# android.jar es el reemplazo estándar de aapt -I.
FRAMEWORK="${ANDROID_FRAMEWORK_RES:-/system/framework/framework-res.apk}"
if [ ! -f "$FRAMEWORK" ]; then
  FRAMEWORK="$JAR"
fi
MIN_API=26
TARGET_API=36
NAME=albion-trading

# build.sh exporta la versión real; aquí hay una válida por si se invoca solo.
VERSION_NAME="${VERSION_NAME:-0.0.0-test}"
VERSION_CODE="${VERSION_CODE:-1}"

if [ ! -f "$JAR" ]; then
  echo "ERROR: falta $JAR (android.jar de la plataforma)." >&2
  exit 1
fi

rm -rf out gen
mkdir -p out gen dist

echo "[compile] aapt: recursos + R.java"
aapt package -f \
  -M AndroidManifest.xml \
  -I "$FRAMEWORK" \
  -S res \
  -A assets \
  -J gen \
  --min-sdk-version "$MIN_API" \
  --target-sdk-version "$TARGET_API" \
  --version-code "$VERSION_CODE" \
  --version-name "$VERSION_NAME" \
  -F "dist/$NAME-unsigned.apk"

echo "[compile] javac ($VERSION_NAME / $VERSION_CODE)"
find src gen -name '*.java' | sort > .sources.txt
# Sin -nowarn: los avisos ya no se ocultan. -Xlint:-options solo silencia
# "source 8 es antiguo", que aquí es intencionado (minSdk 26 y sin desugaring).
#
# Fase 2 completada: la app compila con 0 avisos. Los fragmentos ya son de
# AndroidX y Atrás pasa por OnBackPressedCallback. Se cuentan igualmente para
# que CUALQUIER aviso nuevo (unchecked, fallthrough, serial, cast…) se vea y
# haga saltar un ATENCIÓN.
# Fase 3: Kotlin compila con AGP (built_in_kotlinc). Esas clases NO las produce
# javac, así que se toman del build de Gradle y se añaden al classpath.
KOTLIN_OUT="$ROOT/app/build/intermediates/built_in_kotlinc/release/compileReleaseKotlin/classes"
CP="$JAR"
if [ -d "$KOTLIN_OUT" ]; then
  CP="$CP:$KOTLIN_OUT"
else
  echo "[compile] aviso: no hay clases Kotlin compiladas ($KOTLIN_OUT)."
  echo "[compile] ejecuta antes: bash gradle.sh"
fi
if [ -d "$LIBS" ]; then
  # Las bibliotecas de AndroidX van aparte: el bootclasspath es solo el SDK.
  for j in "$LIBS"/*.jar; do
    [ -e "$j" ] && CP="$CP:$j"
  done
fi

javac -source 8 -target 8 -bootclasspath "$JAR" -cp "$CP" -encoding UTF-8 \
  -Xlint:all,-options -Xmaxwarns 10000 \
  -d out @.sources.txt 2> .javac.log || { cat .javac.log; exit 1; }

total_warnings=$(grep -c 'warning:' .javac.log || true)
deprecation_warnings=$(grep -c 'warning: \[deprecation\]' .javac.log || true)
# Se muestran los avisos que NO son la deprecación conocida.
grep 'warning:' .javac.log | grep -v '\[deprecation\]' || true
echo "[compile] avisos: $total_warnings (deprecación conocida: $deprecation_warnings)"
if [ "$total_warnings" -ne "$deprecation_warnings" ]; then
  # Puerta de calidad: no debe quedar ningún aviso. Cualquier aviso nuevo
  # (unchecked, rawtypes, cast, fallthrough…) para la compilación: si se deja
  # pasar, en dos versiones hay cientos otra vez y nadie los mira.
  echo "[compile] ERROR: hay avisos distintos de la deprecación conocida (arriba)." >&2
  echo "[compile] Corrígelos o justifica el cambio de -Xlint en compile.sh." >&2
  exit 1
fi

# Candado de regresión del total. La Fase 2 dejó el contador a 0: los 814
# avisos de android.app.Fragment y los 7 de Activity.onBackPressed() ya no
# existen. Subirlo es una regresión.
WARNINGS_MAX=0
# La exención de la deprecación conocida es real: se compara el contador SIN
# esas deprecaciones. Antes se comparaba el total con 0, así que cualquier
# deprecación pasaba la primera puerta y moría en esta con un mensaje falso.
real_warnings=$((total_warnings - deprecation_warnings))
if [ "$real_warnings" -gt "$WARNINGS_MAX" ]; then
  echo "[compile] ERROR: $real_warnings avisos (sin contar la deprecación conocida, $deprecation_warnings) superan el límite de $WARNINGS_MAX." >&2
  echo "[compile] Si el aumento es intencionado, sube WARNINGS_MAX y justifícalo." >&2
  exit 1
fi

# Marca de compilación: test.sh --reuse la compara con src/ y res/ (SA4-07).
# Sin ella, --reuse ejecutaba la batería contra clases de una revisión anterior.
touch out/.compiled
echo "[compile] OK: $(find out -name '*.class' | wc -l) clases"
