#!/bin/bash
# Keeps Voice Desk on the Echo connected to this Mac over USB. Leave it running; Ctrl-C stops it.
#   connect.sh            starts the Mac side if needed and restores the USB link whenever the Echo returns
#   connect.sh --install  also installs the app, allows the microphone and makes it the home screen
set -u
cd "$(dirname "$0")/.."
PORT=8765; APK=echo-app/build/voice-desk.apk; host=
trap '[ -z "$host" ] || kill "$host" 2>/dev/null' EXIT
trap 'exit 0' INT TERM
echo_serial() {    # only ever talks to a cronos Echo, never another phone or tablet
    local s
    [ -z "${ECHO_SERIAL:-}" ] || { adb devices | grep -q "^$ECHO_SERIAL	device" && echo "$ECHO_SERIAL"; return; }
    for s in $(adb devices | awk '$2=="device"{print $1}'); do
        [ "$(adb -s "$s" shell getprop ro.product.device </dev/null 2>/dev/null | tr -d '\r')" = cronos ] && { echo "$s"; return; }
    done
}
if ! curl -fs -o /dev/null -m 2 "http://127.0.0.1:$PORT/"; then
    python3 -B desk.py --port $PORT & host=$!
fi
want=${1:-}; was=
while :; do
    s=$(echo_serial)
    if [ -n "$s" ]; then
        if [ "$want" = --install ]; then
            adb -s "$s" install -r "$APK" && adb -s "$s" shell pm grant desk.voice android.permission.RECORD_AUDIO &&
                adb -s "$s" shell cmd package set-home-activity desk.voice/.Screen && want= || { echo "Install failed."; exit 1; }
            adb -s "$s" shell am start -n desk.voice/.Screen >/dev/null
        fi
        # Android forgets the home screen if the app ever crashes, and then asks. Any other choice is left alone.
        if adb -s "$s" shell cmd package resolve-activity --brief -c android.intent.category.HOME -a android.intent.action.MAIN \
                </dev/null 2>/dev/null | grep -q ResolverActivity; then
            adb -s "$s" shell cmd package set-home-activity desk.voice/.Screen >/dev/null </dev/null
            adb -s "$s" shell input keyevent HOME </dev/null
        fi
        if ! adb -s "$s" reverse --list 2>/dev/null | grep -q "tcp:$PORT tcp:$PORT"; then
            adb -s "$s" reverse "tcp:$PORT" "tcp:$PORT" >/dev/null && echo "$(date +%H:%M:%S) Echo connected"
        fi
    elif [ -n "$was" ]; then echo "$(date +%H:%M:%S) Echo disconnected, waiting"; fi
    was=$s
    sleep 3
done
