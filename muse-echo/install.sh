#!/bin/bash
# Puts muse-echo.apk on the Echo, allows what it needs and makes it the home screen.
# Running it again updates the app and keeps the pairing.
#   ./install.sh [serial or address:5555]                  update, or first install without a token
#   ./install.sh --token [serial or address:5555]          also asks for your Muse SDK token and hands it to the app
# The token is typed without being shown. It is never printed, and the copy on this computer is deleted again.
set -euo pipefail
cd "$(dirname "$0")"
PKG=com.musenative.app APK=muse-echo.apk TOKEN=
[ -f "$APK" ] || APK=build/muse-echo.apk      # next to this script in the download, in build after build.sh
if [ "${1:-}" = --token ]; then TOKEN=1; shift; fi
case "${1:-}" in -*) sed -n '2,6p' "$0"; exit 2 ;; esac
stop() { echo "$*" >&2; exit 1; }
command -v adb >/dev/null || stop "adb was not found. On a Mac: brew install --cask android-platform-tools"
[ -f "$APK" ] || stop "Run ./build.sh first."

SERIAL=${1:-}
if [ -z "$SERIAL" ]; then
    LIST=$(adb devices | awk 'NR > 1 && $2 == "device" { print $1 }')
    [ "$(echo "$LIST" | grep -c .)" = 1 ] || stop "Expected exactly one device in \"adb devices\". Connect the Echo, or name it: ./install.sh <serial>"
    SERIAL=$LIST
fi
echo_adb() { adb -s "$SERIAL" "$@" </dev/null; }
[ "$(echo_adb shell getprop ro.product.device | tr -d '\r')" = cronos ] || stop "$SERIAL is not an Echo Show 5 (2nd generation), or it does not answer. Nothing was changed."

if ! OUT=$(echo_adb install -r "$APK" 2>&1); then
    echo "$OUT" >&2
    case "$OUT" in *UPDATE_INCOMPATIBLE*|*signatures\ do\ not\ match*)
        stop "The app on the Echo was signed with another key. Build with that key (MUSE_KEYSTORE). Removing the app also works, but loses the pairing." ;; esac
    stop "The app was not installed."
fi
for p in RECORD_AUDIO ACCESS_FINE_LOCATION; do echo_adb shell pm grant $PKG android.permission.$p; done    # location: Android asks for it before Bluetooth pairing
echo_adb shell cmd package set-home-activity $PKG/.MainActivity >/dev/null
echo_adb shell svc power stayon true                                                                       # the app dims the screen by itself
echo_adb shell settings put secure screensaver_enabled 0
echo_adb shell svc bluetooth enable
echo_adb shell am start -n $PKG/.MainActivity >/dev/null
echo "Installed, and set as the home screen."

if [ -n "$TOKEN" ]; then
    read -r -s -p "Muse SDK token (starts with mgst_, not shown): " t; echo
    case "$t" in mgst_?*) ;; *) stop "That is not an SDK token. Get one at https://gadgets.muse.ai/settings/sdk-tokens and run this again." ;; esac
    umask 077; F=$(mktemp); trap 'rm -f "$F"' EXIT
    printf '%s\n' "$t" > "$F"; unset t
    sleep 3                                                                                                # the app makes its folder when it starts
    echo_adb push "$F" /sdcard/Android/data/$PKG/files/sdk_token >/dev/null
    echo_adb shell am force-stop $PKG; echo_adb shell am start -n $PKG/.MainActivity >/dev/null            # a fresh start moves the token into private storage
    echo "Token handed over. The Echo now shows which device to add in the Muse app on your phone."
fi
