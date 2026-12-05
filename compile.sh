#!/usr/bin/env bash
# Compilación oficial con Gradle (Java + Kotlin + recursos fusionados).
#
# Desde la modernización a Material 3, los recursos del tema y de los
# componentes vienen de AAR y no se pueden fusionar con el aapt v1 manual.
# Gradle compila la variante release y aplica la puerta de 0 avisos de javac
# (-Xlint:all -Werror). El APK de release lo sigue produciendo gradle.sh.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$ROOT"

export ANDROID_HOME="${ANDROID_HOME:-$HOME/android-sdk}"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
# En el dispositivo el JDK no trae almacén de certificados: Gradle lo necesita
# para resolver dependencias. En CI se usa el cacerts del JDK.
if [ -f "$HOME/android-sdk/cacerts.p12" ]; then
  export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:-} -Djavax.net.ssl.trustStore=$HOME/android-sdk/cacerts.p12 -Djavax.net.ssl.trustStorePassword=changeit -Djavax.net.ssl.trustStoreType=PKCS12"
fi

# Velocidad: daemon y caché en local; en CI se arranca limpio y sin offline.
GRADLE_FLAGS="--daemon"
if [ -n "${CI:-}" ]; then
  GRADLE_FLAGS="--no-daemon"
elif [ -d "$HOME/.gradle/caches" ]; then
  GRADLE_FLAGS="--daemon --offline"
fi
echo "[compile] Gradle: app release (Java + Kotlin; 0 avisos)"
if ! gradle $GRADLE_FLAGS -q :app:gateCompile; then
  echo "[compile] reintento sin --offline"
  gradle --daemon -q :app:gateCompile
fi
