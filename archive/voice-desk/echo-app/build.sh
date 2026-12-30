#!/bin/bash
# Builds echo-app/build/voice-desk.apk with plain SDK tools. The signing key stays in ~/Workspace/echo-show5-kit.
set -euo pipefail
umask 077
cd "$(dirname "$0")"
SDK=${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}
BT=$(ls -d "$SDK"/build-tools/* | sort -V | tail -1); JAR=$SDK/platforms/android-30/android.jar
export JAVA_HOME=${JAVA_HOME:-/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home}
KEY=$HOME/Workspace/echo-show5-kit/voice-desk.keystore
rm -rf build; mkdir -p build/classes
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/base.apk -I "$JAR" --manifest AndroidManifest.xml --min-sdk-version 30 \
  --target-sdk-version 30 --version-code 1 --version-name 1.0 build/res.zip
"$JAVA_HOME/bin/javac" -source 8 -target 8 -nowarn -Xlint:-options -classpath "$JAR" -d build/classes src/desk/voice/*.java
"$BT/d8" --release --lib "$JAR" --min-api 30 --output build build/classes/desk/voice/*.class
(cd build && zip -qj base.apk classes.dex)
"$BT/zipalign" -f 4 build/base.apk build/aligned.apk
if [ ! -f "$KEY" ]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore "$KEY" -alias desk -storepass voicedesk -keypass voicedesk \
    -dname CN=VoiceDesk -keyalg RSA -keysize 2048 -validity 10000 2>/dev/null
fi
"$BT/apksigner" sign --ks "$KEY" --ks-pass pass:voicedesk --out build/voice-desk.apk build/aligned.apk
rm -f build/base.apk build/aligned.apk build/res.zip
"$BT/apksigner" verify build/voice-desk.apk && shasum -a 256 build/voice-desk.apk
