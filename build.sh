#!/usr/bin/env bash
# Build d2browser TANPA Gradle — pipeline manual aapt2 + kotlinc + d8.
# Sesuaikan 3 path toolchain di bawah dengan mesin kamu.
set -e
JDK=~/android-toolchain/jdk17
KOTLINC=~/android-toolchain/kotlinc/bin/kotlinc
BT=~/android-toolchain/sdk/build-tools/34.0.0
AJ=~/android-toolchain/sdk/platforms/android-34/android.jar
KEYSTORE=~/workspace/webmini-signing/webmini.keystore   # keystore kamu sendiri
VERSION_CODE=57
VERSION_NAME=1.56

export JAVA_HOME=$JDK PATH=$JDK/bin:$PATH
cd "$(dirname "$0")"

# 1) compile resource (hanya perlu diulang kalau folder res/ berubah)
$BT/aapt2 compile --dir res -o build/res-compiled.zip
# 2) link -> base.apk (res-compiled.zip WAJIB jadi input posisional)
mkdir -p build
$BT/aapt2 link -o build/base.apk -I $AJ --manifest AndroidManifest.xml \
  --min-sdk-version 26 --target-sdk-version 34 \
  --version-code $VERSION_CODE --version-name $VERSION_NAME build/res-compiled.zip
# 3) compile Kotlin
$KOTLINC src/MainActivity.kt -cp $AJ -include-runtime -d build/classes.jar
# 4) dex (folder output harus sudah ada)
rm -rf build/dex && mkdir -p build/dex
$BT/d8 --lib $AJ --output build/dex build/classes.jar
# 5) rakit APK: classes.dex HARUS di root zip, plus assets
cp build/base.apk build/unsigned.apk
(cd build/dex && zip -q ../unsigned.apk classes.dex)
zip -q build/unsigned.apk assets/eruda.js
# 6) align + sign
$BT/zipalign -f 4 build/unsigned.apk build/aligned.apk
$BT/apksigner sign --ks $KEYSTORE --ks-pass pass:webmini2026 --key-pass pass:webmini2026 --out d2browser-v$VERSION_NAME.apk build/aligned.apk
$BT/apksigner verify d2browser-v$VERSION_NAME.apk
echo "OK -> d2browser-v$VERSION_NAME.apk"
