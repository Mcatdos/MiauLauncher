#!/usr/bin/env bash
# Publica una versión: sube el número, compila, copia el APK a release/ y hace push.
# Los teléfonos con MiauLauncher la detectan solos. Uso: ./release.sh 0.6.1 "mensaje"
set -euo pipefail
cd "$(dirname "$0")"
VER="${1:?Uso: ./release.sh X.Y.Z \"mensaje\"}"
MSG="${2:-actualización}"
G=android/app/build.gradle.kts
[ -f android/app/miaulauncher.keystore ] || { echo "Falta android/app/miaulauncher.keystore (la clave de firma)"; exit 1; }
CODE=$(sed -n 's/.*versionCode = \([0-9]*\).*/\1/p' "$G")
sed -i "s/versionCode = $CODE/versionCode = $((CODE + 1))/; s/versionName = \"[^\"]*\"/versionName = \"$VER\"/" "$G"
./build.sh
mkdir -p release
cp android/app/build/outputs/apk/release/app-release.apk release/MiauLauncher.apk
echo "$VER" > release/version.txt
git add -A
git commit -m "MiauLauncher $VER: $MSG"
git pull --rebase origin main
git push origin HEAD:main
