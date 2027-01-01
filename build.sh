#!/bin/bash
# Builds build/tv-home.apk with the plain Android SDK tools (no Gradle).
set -euo pipefail
cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home}"
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
BT="$SDK/build-tools/34.0.0"; JAR="$SDK/platforms/android-34/android.jar"
rm -rf build/gen build/classes build/dex build/libs build/lib
mkdir -p build/gen build/classes build/dex build/libs/assets assets
# Google's offline text recognition: classes, models, and native code for 32-bit ARM, which every such TV can run.
[ -n "$(ls libs/*.aar 2>/dev/null)" ] || ./get-libs.sh
CP=""
for f in libs/*.aar libs/*.jar; do
  n="build/libs/$(basename "${f%.*}").jar"
  case "$f" in
    *.jar) cp "$f" "$n" ;;
    *) unzip -p "$f" classes.jar > "$n"
       inside="$(unzip -Z1 "$f")"
       case "$inside" in *assets/mlkit*) unzip -qo "$f" "assets/*" -d build/libs ;; esac
       case "$inside" in *jni/armeabi-v7a/*) mkdir -p build/lib/armeabi-v7a && unzip -qoj "$f" "jni/armeabi-v7a/*" -d build/lib/armeabi-v7a ;; esac ;;
  esac
  CP="$CP:$n"
done
[ -d build/libs/assets/mlkit-google-ocr-models ] && ls build/lib/armeabi-v7a/*.so >/dev/null || { echo "libs/ is incomplete"; exit 1; }
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -I "$JAR" --manifest AndroidManifest.xml --java build/gen -A assets -A build/libs/assets \
  -0 tflite -0 fb -0 pb -0 binarypb -0 bincfg -0 conv_model -0 lstm_model -o build/base.apk build/res.zip
"$JAVA_HOME/bin/javac" -nowarn -encoding UTF-8 -source 8 -target 8 -bootclasspath "$JAR:$BT/core-lambda-stubs.jar" -cp "${CP#:}" \
  -d build/classes $(find src build/gen -name '*.java')
"$JAVA_HOME/bin/java" -cp "$BT/lib/d8.jar" com.android.tools.r8.R8 --release --min-api 26 --lib "$JAR" \
  --pg-conf rules.pro --output build/dex $(find build/classes -name '*.class') build/libs/*.jar 2>build/r8.log || { tail -20 build/r8.log; exit 1; }
(cd build/dex && zip -q -j ../base.apk classes*.dex)
(cd build && zip -q -r base.apk lib)
"$BT/zipalign" -f 4 build/base.apk build/aligned.apk
# Keep this key: updates only install over an app signed with the same one.
[ -f signing.keystore ] || "$JAVA_HOME/bin/keytool" -genkeypair -keystore signing.keystore -storepass android \
  -keypass android -alias home -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=TV Home" 2>/dev/null
"$BT/apksigner" sign --ks signing.keystore --ks-pass pass:android --out build/tv-home.apk build/aligned.apk
"$BT/apksigner" verify build/tv-home.apk
ls -l build/tv-home.apk
