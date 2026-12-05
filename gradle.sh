#!/usr/bin/env bash
# Construcción con Gradle (Fase 2). El build.sh manual sigue disponible como
# respaldo: los dos producen el MISMO APK firmado con la misma clave.
#
#   bash gradle.sh            → APK de release en dist/
#   bash gradle.sh debug      → APK de debug (más pesado, para depurar)
#
# Requisitos que ya deja preparados este script:
#   $HOME/android-sdk/platforms/android-36/android.jar
#   $HOME/android-sdk/build-tools/36.0.0/{aapt,aapt2,d8,zipalign,apksigner}
#   $HOME/android-sdk/cacerts.p12  (el JDK del dispositivo viene SIN almacén de
#   certificados: sin él, Gradle no puede descargar nada por HTTPS)
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$ROOT"

export ANDROID_HOME="${ANDROID_HOME:-$HOME/android-sdk}"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:-} -Djavax.net.ssl.trustStore=$HOME/android-sdk/cacerts.p12 -Djavax.net.ssl.trustStorePassword=changeit -Djavax.net.ssl.trustStoreType=PKCS12"

if [ ! -f "$HOME/android-sdk/cacerts.p12" ]; then
  echo "[gradle] falta $HOME/android-sdk/cacerts.p12 (almacén de certificados)."
  echo "[gradle] Sin él, Gradle falla al descargar dependencias por HTTPS."
  exit 1
fi

TASK="assembleRelease"
RAPIDO=0
for arg in "$@"; do
  [ "$arg" = "--rapido" ] && RAPIDO=1
done
RAPID_FLAGS=""
[ "$RAPIDO" = "1" ] && RAPID_FLAGS="-PnoMinify"
VARIANT="release"
if [ "${1:-}" = "debug" ]; then
  TASK="assembleDebug"
  VARIANT="debug"
fi

NAME=albion-trading
# Una sola fuente de versión (SA4-04), por orden de prioridad:
#   1. VERSION_NAME/VERSION_CODE del entorno (CI o un build puntual).
#   2. El tag git más reciente (vX.Y.Z), que es lo que publica el CI.
#   3. Los valores de app/build.gradle, si no hay tag.
# Antes build.sh fijaba 9.0.0 y un tag posterior producía un APK que no se
# instalaba encima (INSTALL_FAILED_VERSION_DOWNGRADE).
if [ -z "${VERSION_NAME:-}" ]; then
  VERSION_NAME=$(git describe --tags --abbrev=0 2>/dev/null | sed 's/^v//' || true)
fi
if [ -z "${VERSION_NAME:-}" ]; then
  VERSION_NAME=$(sed -n 's/^        versionName "\(.*\)"/\1/p' app/build.gradle | head -1)
fi
VERSION_NAME=${VERSION_NAME:-0.0.0}
if [ -z "${VERSION_CODE:-}" ]; then
  if echo "$VERSION_NAME" | grep -Eq '^[0-9]+\.[0-9]+\.[0-9]+$'; then
    VERSION_CODE=$(echo "$VERSION_NAME" | awk -F. '{printf "%d%02d%02d", $1, $2, $3}')
  else
    VERSION_CODE=$(sed -n 's/^        versionCode \([0-9]*\).*/\1/p' app/build.gradle | head -1)
  fi
fi
VERSION_CODE=${VERSION_CODE:-0}

# Comprobar el patrón ANTES de sed: si cambia la indentación de build.gradle,
# sed no reemplaza nada y el APK se publicaría con la versión vieja sin avisar.
if ! grep -qE '^        versionCode .*' app/build.gradle; then
  echo "[gradle] ERROR: app/build.gradle no tiene 'versionCode' con la indentación esperada." >&2
  echo "[gradle] No se puede fijar la versión; revisa el bloque defaultConfig." >&2
  exit 1
fi
if ! grep -qE '^        versionName .*' app/build.gradle; then
  echo "[gradle] ERROR: app/build.gradle no tiene 'versionName' con la indentación esperada." >&2
  echo "[gradle] No se puede fijar la versión; revisa el bloque defaultConfig." >&2
  exit 1
fi
sed -i "s/^        versionCode .*/        versionCode $VERSION_CODE/" app/build.gradle
sed -i "s/^        versionName .*/        versionName \"$VERSION_NAME\"/" app/build.gradle

# Velocidad: daemon y caché en local; en CI se arranca limpio y sin offline.
GRADLE_FLAGS="--daemon"
if [ -n "${CI:-}" ]; then
  GRADLE_FLAGS="--no-daemon"
elif [ -d "$HOME/.gradle/caches" ]; then
  GRADLE_FLAGS="--daemon --offline"
fi
echo "[gradle] $TASK (versión $VERSION_NAME, código $VERSION_CODE)"
if ! gradle $GRADLE_FLAGS -q ":app:$TASK" $RAPID_FLAGS; then
  echo "[gradle] reintento sin --offline"
  gradle --daemon -q ":app:$TASK" $RAPID_FLAGS
fi

OUT="app/build/outputs/apk/$VARIANT/app-$VARIANT.apk"
if [ ! -f "$OUT" ]; then
  echo "[gradle] no se encontró el APK de salida ($OUT)"
  exit 1
fi

mkdir -p dist
DEST="dist/$NAME-$VERSION_NAME-$VARIANT.apk"
cp "$OUT" "$DEST"

# Firmar solo el release. El APK de debug ya sale firmado por Gradle con la
# clave de debug (app/build.gradle) y no debe re-firmarse con la de release.
# Antes de A-06 el destino no llevaba la variante: el debug se copiaba con el
# MISMO nombre que el release y lo pisaba. sign_apk.sh sigue siendo el único
# punto de firma para lo que se publica (release y CI), sin --lineage.
if [ "$VARIANT" = "release" ]; then
  bash "$ROOT/sign_apk.sh" "$DEST"
fi

echo "[gradle] APK: $DEST ($(wc -c < "$DEST") bytes)"
APKSIGNER_VERIFY="${APKSIGNER:-$(command -v apksigner 2>/dev/null || true)}"
if [ -z "$APKSIGNER_VERIFY" ]; then
  APKSIGNER_VERIFY="$(ls -1d "$ANDROID_HOME"/build-tools/*/apksigner 2>/dev/null | sort -V | tail -1)"
fi
"$APKSIGNER_VERIFY" verify --print-certs "$DEST" 2>/dev/null \
  | grep -m1 "certificate SHA-256" || true
