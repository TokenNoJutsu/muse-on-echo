#!/bin/bash
# Runs connect.sh in the background from login, so the Echo works whenever this Mac is on and connected.
#   start-at-login.sh          turn on (also starts it now)
#   start-at-login.sh --off    turn off and remove
set -eu
NAME=desk.voice.echo
PLIST=$HOME/Library/LaunchAgents/$NAME.plist
HERE=$(cd "$(dirname "$0")" && pwd -P)
LOG=$HOME/Library/Logs/voice-desk-echo.log
launchctl bootout "gui/$(id -u)/$NAME" 2>/dev/null || true
if [ "${1:-}" = --off ]; then rm -f "$PLIST"; echo "Voice Desk no longer starts at login."; exit 0; fi
mkdir -p "${PLIST%/*}"; rm -f "$PLIST"
B=/usr/libexec/PlistBuddy
"$B" -c "Add :Label string $NAME" -c "Add :ProgramArguments array" -c "Add :ProgramArguments:0 string /bin/bash" \
     -c "Add :ProgramArguments:1 string $HERE/connect.sh" -c "Add :RunAtLoad bool true" -c "Add :KeepAlive bool true" \
     -c "Add :ThrottleInterval integer 15" -c "Add :ProcessType string Interactive" \
     -c "Add :EnvironmentVariables dict" -c "Add :EnvironmentVariables:PATH string /opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin" \
     -c "Add :StandardOutPath string $LOG" -c "Add :StandardErrorPath string $LOG" "$PLIST" >/dev/null
chmod 600 "$PLIST"; plutil -lint "$PLIST" >/dev/null
for _ in 1 2 3 4 5; do launchctl bootstrap "gui/$(id -u)" "$PLIST" 2>/dev/null && { echo "Voice Desk now starts at login. Log: $LOG"; exit 0; }; sleep 1; done
echo "macOS did not start it."; exit 1
