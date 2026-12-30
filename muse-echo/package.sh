#!/bin/bash
# Makes build/muse-on-echo-app-<version>.zip, the ready-made download: the app, its installers for Mac and Windows, and the licenses.
# Run ./build.sh first. The zip holds exactly the files named here. A preview build or one with a token inside is refused.
set -euo pipefail
cd "$(dirname "$0")"
APK=build/muse-echo.apk
[ -f "$APK" ] || { echo "Run ./build.sh first." >&2; exit 1; }
V=$(sed -n 's/.*--version-name \([0-9.]*\).*/\1/p' build.sh)
NAME=muse-on-echo-app-$V      # GitHub names its own archive of the source code muse-on-echo-$V
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT; D=$T/$NAME
unzip -p "$APK" > "$T/all"      # into a file: "grep -q" at the end of a pipe would hide a hit behind pipefail
LC_ALL=C grep -aq 'PreviewActivity' "$T/all" && { echo "This is a preview build. Run ./build.sh without PREVIEW." >&2; exit 1; }
LC_ALL=C grep -aqE 'mgst_[A-Za-z0-9_-]{8}' "$T/all" && { echo "There is an SDK token in the app. Nothing was packed." >&2; exit 1; }
mkdir -p "$D/licenses" "$D/assets/fonts"
cp "$APK" install.sh install.ps1 ../device/top-button.sh ../device/top-button.ps1 NOTICE LICENSE "$D"
cp licenses/EXECUTORCH.txt "$D/licenses"; cp assets/fonts/OFL.txt "$D/assets/fonts"
cat > "$D/README.txt" <<'EOF'
Muse on Echo: the ready-made app for an Echo Show 5 (2nd generation, 2021) that already runs LineageOS 18.1.
It does not work on an Echo that still runs Alexa. The guide starts there:
https://github.com/TokenNoJutsu/muse-on-echo

1. Install adb, if you don't have it.
   Mac:      brew install --cask android-platform-tools
   Windows:  winget install Google.PlatformTools

2. Turn on USB debugging and Rooted debugging on the Echo and connect it.

3. Open a terminal in this folder. On a Mac, type "cd " with a space, drag this folder into the Terminal
   window and press Return. On Windows, right-click an empty spot in this folder and choose Open in Terminal.

4. Make the button on top only a microphone switch. Otherwise it also turns off the screen. The Echo restarts.
   Mac:      bash top-button.sh
   Windows:  powershell -ExecutionPolicy Bypass -File top-button.ps1

5. Install the app.
   Mac:      bash install.sh --token
   Windows:  powershell -ExecutionPolicy Bypass -File install.ps1 -Token

It asks for your own Muse SDK token (https://gadgets.muse.ai/settings/sdk-tokens). No token is included, and
yours is personal: don't share it. To update the app later, leave out the token option.

This was made and tested on a Mac. Windows is not fully tested. No warranty, see LICENSE.
Not made, endorsed or supported by Amazon or Meta.
EOF
rm -f "build/$NAME.zip"
( cd "$T" && find "$NAME" -exec touch -t 202612300000 {} + && find "$NAME" -type f | LC_ALL=C sort | zip -X -q "$OLDPWD/build/$NAME.zip" -@ )
echo "Packed build/$NAME.zip"; unzip -l "build/$NAME.zip" | awk 'NR > 3 && $4 { print "  " $4 }'
( cd build && shasum -a 256 "$NAME.zip" )
