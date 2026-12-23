#!/usr/bin/env bash
# Compila MiauLauncher en CachyOS / Arch.
# Requisitos (una vez):
#   sudo pacman -S --needed rustup jdk21-openjdk unzip
#   rustup default stable && rustup target add aarch64-linux-android
#   cargo install cargo-ndk
#   SDK de Android en ~/Android/Sdk con: platform-tools, platforms;android-35, build-tools;35.0.0, ndk;27.2.12479018
#   (Android Studio lo instala solo, o usa cmdline-tools + sdkmanager)
set -euo pipefail
cd "$(dirname "$0")"

export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$(ls -d "$ANDROID_HOME"/ndk/* 2>/dev/null | sort -V | tail -1)}"
[ -d "$ANDROID_HOME" ] || { echo "No encuentro el SDK en $ANDROID_HOME"; exit 1; }
[ -d "$ANDROID_NDK_HOME" ] || { echo "No encuentro el NDK (instala ndk;27.2.12479018)"; exit 1; }

echo "==> Pruebas del núcleo Rust"
(cd core && cargo test --release)

echo "==> APK"
cd android
echo "sdk.dir=$ANDROID_HOME" > local.properties
./gradlew assembleRelease

APK=app/build/outputs/apk/release/app-release.apk
echo "Listo: android/$APK"
if command -v adb >/dev/null && adb get-state >/dev/null 2>&1; then
    echo "==> Instalando en el teléfono conectado"
    adb install -r "$APK"
fi
