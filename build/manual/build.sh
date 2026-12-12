#!/bin/sh
# Manual APK build for Hatch by CJVFX, for this sandbox VM where
# Gradle cannot run (its daemon talks over a loopback socket the
# VM intercepts). This drives the same official tools AGP uses:
# aidl -> aapt2 compile + link -> javac -> d8 -> zipalign ->
# apksigner with the project's own debug keystore (build/manual/
# debug.keystore - the key every Hatch build so far is signed
# with; do not change it, or updates stop installing). The Gradle
# project is standard and builds normally on a regular machine.
#
# Usage: sh build/manual/build.sh
set -e
cd "$(dirname "$0")/../.."

JDK="$HOME/workspace/toolchain/jdk17/bin"
export PATH="$JDK:$PATH"
BT="$HOME/workspace/toolchain/android-sdk/build-tools/34.0.0"
AJAR="$HOME/workspace/toolchain/android-sdk/platforms/android-34/android.jar"
M=build/manual
SHIZUKU="$M/shizuku/x-api/classes.jar:$M/shizuku/x-aidl/classes.jar:$M/shizuku/x-provider/classes.jar:$M/shizuku/x-shared/classes.jar"

rm -rf "$M/gen" "$M/classes" "$M/dex" "$M/res.zip" "$M/base.apk" \
    "$M/classes.jar" "$M/unaligned.apk" "$M/aligned.apk" "$M/unsigned.apk"
mkdir -p "$M/gen" "$M/classes" "$M/dex"

echo "## aidl"
"$BT/aidl" -Iapp/src/main/aidl -o"$M/gen" \
    app/src/main/aidl/com/cjd/spaceextract/IPrivPipe.aidl

echo "## aapt2 compile + link"
"$BT/aapt2" compile --dir app/src/main/res -o "$M/res.zip"
"$BT/aapt2" link -o "$M/base.apk" -I "$AJAR" \
    --manifest "$M/AndroidManifest.xml" \
    --min-sdk-version 26 --target-sdk-version 34 \
    --version-code 14 --version-name 0.14 \
    --java "$M/gen" "$M/res.zip"

echo "## javac"
find app/src/main/java "$M/gen" -name '*.java' > "$M/sources.txt"
"$JDK/javac" -encoding UTF-8 -cp "$AJAR:$SHIZUKU" -d "$M/classes" \
    @"$M/sources.txt"

echo "## d8"
"$JDK/jar" --create --file "$M/classes.jar" -C "$M/classes" .
"$BT/d8" --min-api 26 --output "$M/dex" "$M/classes.jar" \
    $M/shizuku/x-api/classes.jar $M/shizuku/x-aidl/classes.jar \
    $M/shizuku/x-provider/classes.jar $M/shizuku/x-shared/classes.jar

echo "## package + align + sign"
cp "$M/base.apk" "$M/unaligned.apk"
(cd "$M/dex" && zip -q "../unaligned.apk" classes*.dex)
"$BT/zipalign" -f -p 4 "$M/unaligned.apk" "$M/aligned.apk"
mkdir -p app/build/outputs/apk/debug
"$BT/apksigner" sign \
    --ks "$M/debug.keystore" --ks-pass pass:android \
    --key-pass pass:android --ks-key-alias androiddebugkey \
    --out app/build/outputs/apk/debug/app-debug.apk "$M/aligned.apk"

echo "## verify"
"$BT/apksigner" verify --print-certs app/build/outputs/apk/debug/app-debug.apk
"$BT/aapt2" dump badging app/build/outputs/apk/debug/app-debug.apk | head -3
ls -l app/build/outputs/apk/debug/app-debug.apk
