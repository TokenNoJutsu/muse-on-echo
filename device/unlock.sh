#!/bin/bash
# Owner-approved unlock. Usage: unlock.sh I-HAVE-OWNER-GO-AHEAD
set -u -o pipefail
umask 077
cd "$(dirname "$0")"
[ "${1:-}" = I-HAVE-OWNER-GO-AHEAD ] || { echo "Refusing: this rewrites the bootloader and needs the owner's go-ahead."; exit 9; }
export ECHO_LOG=${ECHO_LOG:-$HOME/Workspace/echo-show5-unlock-2026-12-29.txt}
W=$HOME/Workspace/echo-show5-kit/firebreak-2.0.1-py3-none-any.whl
echo "832b26c1b0940f4067d5ae3cb5216df42e4507a1e35fde08557c2f359c1954c7  $W" | shasum -a 256 -c - || exit 8
./fastboot-probe.sh 20 || { echo "Refusing: the bootloader check did not pass."; exit 7; }
echo "[$(date +%Y-%m-%dT%H:%M:%S%z)] unlock: starting firebreak twrp, owner approved" | tee -a "$ECHO_LOG"
./unlock-to-twrp.exp 2>&1 | sed -l -E 's/[A-Z0-9]{16}/[serial]/g' | tee -a "$ECHO_LOG"
r=${PIPESTATUS[0]}
echo "[$(date +%Y-%m-%dT%H:%M:%S%z)] unlock: finished with $r" | tee -a "$ECHO_LOG"
exit "$r"
