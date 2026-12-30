#!/bin/bash
# After the unlock, with the Echo in TWRP.
#   install-os.sh backup DIR                         copies the whole Echo to DIR on the Mac (reads only)
#   install-os.sh install DIR I-HAVE-OWNER-GO-AHEAD  erases Fire OS and installs LineageOS, only after a good backup in DIR
set -u -o pipefail
umask 077
KIT=$HOME/Workspace/echo-show5-kit
WHEEL=$KIT/firebreak-2.0.1-py3-none-any.whl
ZIP=${ECHO_ZIP:-$KIT/lineage-18.1-20261101-UNOFFICIAL-cronos.zip}
ZIP_SHA=${ECHO_ZIP_SHA:-45f5464ca6ec8b518a66d916de87d8865b73f03c77a487d21155cadcdfe9fa22}
LOG=${ECHO_LOG:-$HOME/Workspace/echo-show5-unlock-2026-12-29.txt}
say() { echo "[$(date +%Y-%m-%dT%H:%M:%S%z)] os: $*" | tee -a "$LOG"; }
stop() { say "STOP: $*"; exit 1; }
hide() { sed -l -E 's/[A-Z0-9]{16}/[serial]/g' | tee -a "$LOG"; }

in_twrp() {
    [ "$(adb devices | awk 'NR>1 && NF==2' | wc -l | tr -d ' ')" = 1 ] || stop "expected exactly one adb device"
    [ "$(adb get-state 2>/dev/null)" = recovery ] || stop "the Echo is not in TWRP"
    [ "$(adb shell getprop ro.product.device | tr -d '\r')" = cronos ] || stop "this is not a cronos Echo"
}
good_backup() {
    [ -s "$1/backup.json" ] && python3 -m json.tool "$1/backup.json" >/dev/null || stop "no readable backup.json in $1"
    local n=0 f
    while IFS= read -r -d '' f; do gzip -t "$f" || stop "damaged backup file $(basename "$f")"; n=$((n + 1)); done \
        < <(find "$1" -name '*.gz' -print0)
    [ "$n" -gt 0 ] || stop "the backup holds no partition files"
    say "backup checked: $n compressed files, $(du -sh "$1" | cut -f1 | tr -d ' ')"
}

case "${1:-}" in
backup)
    [ -n "${2:-}" ] || stop "name a new folder for the backup"
    [ -z "$(ls -A "$2" 2>/dev/null)" ] || stop "$2 is not empty"
    in_twrp
    say "backup: starting"
    uvx --python 3.12 --from "$WHEEL" firebreak backup --no-update-check --verbose "$2" </dev/null 2>&1 | hide
    r=${PIPESTATUS[0]}; [ "$r" = 0 ] || stop "backup ended with $r"
    good_backup "$2" ;;
install)
    [ "${3:-}" = I-HAVE-OWNER-GO-AHEAD ] || { echo "Refusing: this erases Fire OS and needs the owner's go-ahead."; exit 9; }
    good_backup "$2"
    echo "$ZIP_SHA  $ZIP" | shasum -a 256 -c - >/dev/null || stop "the LineageOS file does not match its checksum"
    in_twrp
    say "install: erasing data, cache and system, owner approved"
    adb shell twrp format data 2>&1 | hide || stop "format failed"
    for p in cache dalvik system; do adb shell twrp wipe $p 2>&1 | hide || stop "wipe $p failed"; done
    adb shell twrp sideload 2>&1 | hide
    for _ in $(seq 30); do [ "$(adb get-state 2>/dev/null)" = sideload ] && break; sleep 1; done
    [ "$(adb get-state 2>/dev/null)" = sideload ] || stop "TWRP did not enter sideload mode"
    adb sideload "$ZIP" 2>&1 | tr '\r' '\n' | tail -2 | hide      # 47% and then "Total xfer: 1.00x" is a normal finish
    for _ in $(seq 180); do [ "$(adb get-state 2>/dev/null)" = recovery ] && break; sleep 1; done
    adb shell cat /tmp/recovery.log | grep -q 'Updater process ended with RC=0' || stop "the installer did not report success; stay in TWRP"
    say "install: LineageOS written, installer reported RC=0"
    adb shell twrp format data 2>&1 | hide || stop "second format failed; stay in TWRP"
    adb reboot && say "restarting into LineageOS" ;;
*) sed -n 2,4p "$0"; exit 2 ;;
esac
