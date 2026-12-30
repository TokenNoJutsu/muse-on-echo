#!/bin/bash
# LineageOS treats the Echo's top button as a power button, so muting the microphone also puts the screen to sleep.
# This makes it only the microphone switch (F12, which the Muse app listens for). It needs Rooted debugging.
#   top-button.sh          apply, then restart the Echo
#   top-button.sh --undo   go back to the power button, then restart
# It adds one small file on the data partition. LineageOS itself is not changed, and a factory reset removes it.
set -eu
F=/data/system/devices/keylayout/gpio-privacy-button.kl
[ "$(adb shell getprop ro.product.device | tr -d '\r')" = cronos ] || { echo "No cronos Echo connected."; exit 1; }
adb root >/dev/null; sleep 2; adb wait-for-device
[ "$(adb shell id -u | tr -d '\r')" = 0 ] || { echo "Turn on Rooted debugging in Developer options first."; exit 1; }
if [ "${1:-}" = --undo ]; then
    adb shell rm -f "$F"
else
    adb shell "mkdir -p ${F%/*} && printf 'key 116   F12\n' > $F && chown -R system:system /data/system/devices &&
        chmod 755 /data/system/devices ${F%/*} && chmod 644 $F && restorecon -R /data/system/devices && ls -lZ $F"
fi
adb reboot
echo "Restarting the Echo."
