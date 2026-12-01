#!/usr/bin/env bash
# Build de Albion Tracker: compilación y pruebas sin Gradle; el APK se delega
# en gradle.sh (necesario para fusionar los recursos de AndroidX).
# Requiere: javac/java (OpenJDK 21), aapt.
#
# Este script NO produce el APK: desde que la app usa AndroidX (RecyclerView),
# el camino manual no puede fusionar los recursos de los AAR (falta
# androidx/recyclerview/R$attr) y el APK compila, se firma... y se cierra al
# inflar la primera lista. Por eso el APK release se delega en gradle.sh, que
# fusiona los recursos con AGP y firma con la misma clave.
#
# Pasos: compile.sh → test.sh → gradle.sh (APK release en dist/).
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$ROOT"

NAME=albion-trading
# La versión NO se fija aquí: gradle.sh la resuelve en un solo sitio
# (variable de entorno → tag vX.Y.Z → app/build.gradle). Este script solo
# prepara y prueba; el APK lo firma gradle.sh con esa misma versión.

# Solo se borran artefactos regenerables. dist/ NO se vacía: ahí viven los APK
# de versiones anteriores (7.21.1, 8.0.0…), que antes se perdían en cada build.
rm -rf out gen dex tests-out .javac.log
rm -f "dist/$NAME-unsigned.apk" "dist/$NAME-aligned.apk"
mkdir -p dist

echo "[1/3] compilación (recursos + javac)"
bash compile.sh

echo "[2/3] tests automáticos"
bash test.sh --reuse

# --- APK: delegado en gradle.sh ---------------------------------------------
# El APK manual no es una alternativa válida: los jars de libs/ traen las
# CLASES de AndroidX pero no sus RECURSOS, y AGP es quien genera y fusiona esa
# tabla (con R8 acaba integrada). Aquí no hay nada de eso, así que el artefacto
# arrancaría y moriría con NoClassDefFoundError: androidx/recyclerview/R$attr.
# En vez de dejar un camino roto, se delega el APK en gradle.sh (misma versión,
# misma clave, mismos secrets).
echo "[3/3] APK: delegando en gradle.sh (AndroidX + firma)"
exec bash gradle.sh
