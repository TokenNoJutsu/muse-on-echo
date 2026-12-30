#!/bin/bash
# Waits for the Echo in stock fastboot, then reads its bootloader values. Never writes to the device.
# Usage: fastboot-probe.sh [seconds to wait]   Exit: 0 unlockable, 1 stop, 2 never appeared
set -u
umask 077
WAIT=${1:-7200}
LOG=${ECHO_LOG:-$HOME/Workspace/echo-show5-unlock-2026-12-29.txt}
KNOWN="44072a3-20240709_162755 3c87b1c-20220128_013456"   # LKs amonet-cronos v2.0.2 accepts
say() { printf '[%s] %s\n' "$(date +%Y-%m-%dT%H:%M:%S%z)" "$*" | tee -a "$LOG"; }
var() { timeout 8 fastboot getvar "$1" 2>&1 | tr -d '\r' | sed -n "s/^\((bootloader) \)\{0,1\}$1: *//p" | head -1; }

say "probe: waiting up to ${WAIT}s for fastboot (read-only)"
end=$((SECONDS + WAIT))
until [ "$(timeout 5 fastboot devices 2>/dev/null | grep -c 'fastboot')" = 1 ]; do
  [ $SECONDS -ge $end ] && { say "probe: no fastboot device appeared"; exit 2; }
  sleep 1
done
say "probe: fastboot device present"
product=$(var product); lk=$(var lk_build_desc); pl=$(var pl_build_desc); unlocked=$(var unlock_status)
say "probe: product=${product:-<empty>} lk_build_desc=${lk:-<empty>} pl_build_desc=${pl:-<empty>} unlock_status=${unlocked:-<empty>}"
[ "$product" = CRONOS ] || { say "VERDICT stop: product is not CRONOS"; exit 1; }
[ "$unlocked" = true ] && { say "VERDICT stop: already unlocked, fastbrick is not needed"; exit 1; }
[ "$unlocked" = false ] || { say "VERDICT stop: unlock_status could not be read"; exit 1; }
case " $KNOWN " in
  *" ${lk:-none} "*) say "VERDICT unlockable: LK is one amonet-cronos v2.0.2 supports"; exit 0 ;;
  *) say "VERDICT stop: LK is not on the supported list"; exit 1 ;;
esac
