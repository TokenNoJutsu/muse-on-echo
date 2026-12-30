#!/bin/bash
# Builds build/muse-echo.apk. PREVIEW=1 adds the preview screen with made-up data; install that build only to look at the design.
# Based on build.sh of muse-for-echoshow (Apache License 2.0), largely rewritten. See NOTICE.
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}"
JHOME="${JAVA_HOME_21:-/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home}"
# The Echo only takes updates signed with the key of the app it already has. Another key means uninstalling, which loses the pairing.
KEY="${MUSE_KEYSTORE:-$HOME/Workspace/echo-show5-kit/muse-for-echoshow/debug.keystore}"
[ -f "$KEY" ] || { echo "Signing key not found: $KEY. Set MUSE_KEYSTORE to yours. If you have none yet, make one as in docs/SETUP.md, step 6." >&2; exit 1; }
[ -x "$JHOME/bin/javac" ] || { echo "JDK 21 not found: $JHOME" >&2; exit 1; }
export JAVA_HOME="$JHOME"
BT=$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)
JAR=$(ls "$SDK"/platforms/android-*/android.jar | sort -V | tail -1)
rm -rf build; mkdir -p build/gen build/classes
SRC=src; cp AndroidManifest.xml build/AndroidManifest.xml
if [ "${PREVIEW:-}" = 1 ]; then
    SRC="src preview"
    sed -i '' 's|<!--preview-->|<activity android:name=".PreviewActivity" android:exported="true" android:launchMode="singleTask" android:screenOrientation="landscape"/>|' build/AndroidManifest.xml
fi
"$BT/aapt2" compile --dir res -o build/res.zip
# Target 28 on purpose: from 29 on, Android refuses an app's request to re-join Wi-Fi, which WifiHeal needs.
"$BT/aapt2" link -o build/base.apk -I "$JAR" --manifest build/AndroidManifest.xml --java build/gen \
    --min-sdk-version 28 --target-sdk-version 28 --version-code 3 --version-name 3.0 -A assets build/res.zip
"$JHOME/bin/javac" -source 8 -target 8 -nowarn -classpath "$JAR" -d build/classes $(find $SRC build/gen -name '*.java') 2>&1 | { grep -v '^warning: \[options\]\|^[0-9]* warning' || true; }
"$BT/d8" --lib "$JAR" --min-api 30 --output build/ $(find build/classes -name '*.class')
cp build/base.apk build/unsigned.apk
( cd build && zip -j -q unsigned.apk classes.dex )
( cd native && zip -r -q ../build/unsigned.apk lib )
"$BT/zipalign" -f -p 4 build/unsigned.apk build/aligned.apk
"$BT/apksigner" sign --ks "$KEY" --ks-pass pass:android --key-pass pass:android --out build/muse-echo.apk build/aligned.apk
ls -la build/muse-echo.apk | awk '{print "Built build/muse-echo.apk,", $5, "bytes"}'
