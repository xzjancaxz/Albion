#!/usr/bin/env bash
# Firma compartida: la usan gradle.sh y el workflow de CI para que el APK
# publicado sea SIEMPRE el mismo que produce la compilación local.
#
#   bash sign_apk.sh <ruta-del-apk>
#
# Firma con la clave única del proyecto (keystore.jks, .kspass y .keypass). Si
# falta el material, deja el APK tal cual (firmado por AGP con la misma clave) y
# lo avisa. Nunca lee las contraseñas a la salida: las copia a ficheros
# temporales con permisos 600 que se borran al terminar.
#
# Rutas (se pueden sobrescribir por entorno):
#   ALBION_SIGN_ROOT  carpeta con keystore.jks, .kspass y .keypass
#                     (por defecto, la carpeta de este script)
#   APKSIGNER         binario apksigner (por defecto, el build-tools más nuevo del SDK)
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
APK="${1:-}"
if [ -z "$APK" ] || [ ! -f "$APK" ]; then
  echo "[firma] ERROR: falta el APK a firmar (uso: bash sign_apk.sh <apk>)" >&2
  exit 1
fi

SIGN_ROOT="${ALBION_SIGN_ROOT:-$ROOT}"
if [ -z "${APKSIGNER:-}" ]; then
  # En el dispositivo el PATH trae el wrapper de apksigner del toolchain;
  # en CI, el build-tools que instala el workflow. Solo si no hay ninguno se
  # busca en el SDK (y se elige el más nuevo).
  if command -v apksigner >/dev/null 2>&1; then
    APKSIGNER="$(command -v apksigner)"
  else
    for candidate in $(ls -1d "${ANDROID_HOME:-$HOME/android-sdk}"/build-tools/*/apksigner 2>/dev/null | sort -V); do
      [ -x "$candidate" ] && APKSIGNER="$candidate"
    done
  fi
fi
APKSIGNER="${APKSIGNER:-}"

if [ ! -x "$APKSIGNER" ]; then
  echo "[firma] no se encontró apksigner en $APKSIGNER" >&2
  echo "[firma] define APKSIGNER o ANDROID_HOME" >&2
  exit 1
fi

# La condición comprueba TODOS los ficheros que después se leen: con
# set -euo pipefail, un cat de un fichero ausente mataría el script a mitad
# (APK ya en dist/ y sin verificación).
if [ ! -f "$SIGN_ROOT/keystore.jks" ] || [ ! -f "$SIGN_ROOT/.kspass" ] \
    || [ ! -f "$SIGN_ROOT/.keypass" ]; then
  echo "[firma] sin keystore.jks/.kspass/.keypass en $SIGN_ROOT: se deja la firma de Gradle" >&2
  exit 0
fi

PASS_DIR="$(mktemp -d)"
cleanup() {
  rm -rf "$PASS_DIR"
  rm -f "$APK.signed" "$APK.signed.idsig"
}
trap cleanup EXIT
chmod 700 "$PASS_DIR"
printf '%s' "$(cat "$SIGN_ROOT/.kspass")" > "$PASS_DIR/ks"
printf '%s' "$(cat "$SIGN_ROOT/.keypass")" > "$PASS_DIR/key"
chmod 600 "$PASS_DIR/ks" "$PASS_DIR/key"

echo "[firma] firmando $APK con la clave del proyecto"
"$APKSIGNER" sign \
  --ks "$SIGN_ROOT/keystore.jks" --ks-key-alias albion \
  --ks-pass "file:$PASS_DIR/ks" --key-pass "file:$PASS_DIR/key" \
  --out "$APK.signed" "$APK"
mv "$APK.signed" "$APK"

# Resumen verificable: si la firma no valida, apksigner falla y el script
# termina con error (set -e), en vez de publicar un APK roto.
CERTS="$("$APKSIGNER" verify --print-certs "$APK")"
printf '%s\n' "$CERTS" | grep -m3 -E "Signer #|certificate SHA-256" || true
