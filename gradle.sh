#!/usr/bin/env bash
# Construcción con Gradle (Fase 2). El build.sh manual sigue disponible como
# respaldo: los dos producen el MISMO APK firmado con la misma clave.
#
#   bash gradle.sh            → APK de release en dist/
#   bash gradle.sh debug      → APK de debug (más pesado, para depurar)
#
# Requisitos que ya deja preparados este script:
#   $HOME/android-sdk/platforms/android-34/android.jar
#   $HOME/android-sdk/build-tools/34.0.0/{aapt,aapt2,d8,zipalign,apksigner}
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
VARIANT="release"
if [ "${1:-}" = "debug" ]; then
  TASK="assembleDebug"
  VARIANT="debug"
fi

NAME=albion-trading
VERSION_NAME=$(grep '^export VERSION_NAME=' build.sh | cut -d= -f2)
VERSION_CODE=$(grep '^export VERSION_CODE=' build.sh | cut -d= -f2)
VERSION_NAME=${VERSION_NAME:-0.0.0}
VERSION_CODE=${VERSION_CODE:-0}

# La versión se copia del build.sh ANTES de compilar: si se hiciera después,
# el APK saldría con la versión anterior.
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

echo "[gradle] $TASK (versión $VERSION_NAME, código $VERSION_CODE)"
gradle --no-daemon -q ":app:$TASK"

OUT="app/build/outputs/apk/$VARIANT/app-$VARIANT.apk"
if [ ! -f "$OUT" ]; then
  echo "[gradle] no se encontró el APK de salida ($OUT)"
  exit 1
fi

mkdir -p dist
DEST="dist/$NAME-$VERSION_NAME-gradle.apk"
cp "$OUT" "$DEST"

# Rotación de clave (2026-11-22): AGP firma con la clave vieja; el script
# compartido vuelve a firmar con las dos (vieja + nueva) y el linaje para que el
# APK se instale ENCIMA del que está firmado con la clave vieja, sin desinstalar.
# ALTO-05: gradle.sh y el workflow de CI usan el MISMO script (sign_apk.sh), e
# incluye las comprobaciones de todos los ficheros de contraseña que lee
# (BAJO-12) y la verificación final con apksigner.
bash "$ROOT/sign_apk.sh" "$DEST"

echo "[gradle] APK: $DEST ($(wc -c < "$DEST") bytes)"
"$ANDROID_HOME/build-tools/34.0.0/apksigner" verify --print-certs "$DEST" 2>/dev/null \
  | grep -m1 "certificate SHA-256" || true
