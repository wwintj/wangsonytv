#!/bin/bash
# Builds build/tv-home.apk with the plain Android SDK tools (no Gradle).
set -euo pipefail
cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home}"
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
BT="$SDK/build-tools/34.0.0"; JAR="$SDK/platforms/android-34/android.jar"
rm -rf build/gen build/classes build/dex
mkdir -p build/gen build/classes build/dex assets
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -I "$JAR" --manifest AndroidManifest.xml --java build/gen -A assets -o build/base.apk build/res.zip
"$JAVA_HOME/bin/javac" -nowarn -encoding UTF-8 -source 8 -target 8 -bootclasspath "$JAR:$BT/core-lambda-stubs.jar" \
  -d build/classes $(find src build/gen -name '*.java')
"$BT/d8" --release --min-api 26 --lib "$JAR" --output build/dex $(find build/classes -name '*.class')
(cd build/dex && zip -q -j ../base.apk classes.dex)
"$BT/zipalign" -f 4 build/base.apk build/aligned.apk
# Keep this key: updates only install over an app signed with the same one.
[ -f signing.keystore ] || "$JAVA_HOME/bin/keytool" -genkeypair -keystore signing.keystore -storepass android \
  -keypass android -alias home -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=TV Home" 2>/dev/null
"$BT/apksigner" sign --ks signing.keystore --ks-pass pass:android --out build/tv-home.apk build/aligned.apk
"$BT/apksigner" verify build/tv-home.apk
ls -l build/tv-home.apk
