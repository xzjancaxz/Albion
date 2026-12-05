#!/usr/bin/env bash
# Batería de pruebas automáticas sobre las clases de Gradle (sin JUnit, sin
# emulador). La compilación y la puerta de 0 avisos las hace :app:gateCompile;
# :app:gateTest compila tests/ y ejecuta TestMain en la JVM.
#
#   bash test.sh            compila lo que haga falta y ejecuta la batería
#   bash test.sh --reuse    se acepta por compatibilidad; Gradle ya es incremental
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$ROOT"

export ANDROID_HOME="${ANDROID_HOME:-$HOME/android-sdk}"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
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
echo "[tests] Gradle: :app:gateTest (incluye compilación)"
if ! gradle $GRADLE_FLAGS -q :app:gateTest; then
  echo "[tests] reintento sin --offline"
  gradle --daemon -q :app:gateTest
fi
