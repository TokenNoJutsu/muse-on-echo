#!/bin/bash
# Runs every desktop test, all at the same time. No Android, no Echo, no network needed.
set -uo pipefail
cd "$(dirname "$0")"
JHOME="${JAVA_HOME_21:-/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home}"
OUT=$(mktemp -d); trap 'rm -rf "$OUT"' EXIT
A=src/com/musenative/app V=test/vectors
"$JHOME/bin/javac" -nowarn -d "$OUT/classes" -cp test/lib/org.json.jar \
    $A/{Board,Commands,CommandRunner,Guide,GadgetLink,Refresher,Timers,Chime,ChimePlayer}.java src/com/musenative/pairing/*.java \
    $(find src/com/musenative/{voice,noise,crypto,store} test/fake test/com -name '*.java') > "$OUT/javac.log" 2>&1 \
    || { cat "$OUT/javac.log"; echo "The tests did not compile" >&2; exit 1; }
TESTS="$(cd test && ls com/musenative/app/*Test.java) com/musenative/pairing/PairingTests.java
    com/musenative/crypto/CryptoTest.java com/musenative/noise/{NoiseVector,Transport,Stall}Test.java com/musenative/voice/{Api,VoiceVector,VoiceLoopback}Test.java"
TESTS=$(eval echo $TESTS)
for t in $TESTS; do
    c=${t%.java}; c=${c//\//.}; n=${c##*.}; mkdir -p "$OUT/tmp-$n"
    # VoiceLoopbackTest measures gaps of 40 ms in real time: it waits until the others have started
    ( [ $n = VoiceLoopbackTest ] && sleep 4; "$JHOME/bin/java" -ea -Djava.io.tmpdir="$OUT/tmp-$n" -Dtest.tmp="$OUT/tmp-$n" -Dvectors.pairing=$V/link_pairing_v5.json -Dvectors.tokenproof=$V/mg-token-proof-v1.json \
        -cp "$OUT/classes:test/lib/org.json.jar" "$c" > "$OUT/$n.log" 2>&1; echo $? > "$OUT/$n.code" ) &
done
wait
bad=0
for t in $TESTS; do
    n=$(basename "$t" .java)
    if [ "$(cat "$OUT/$n.code")" = 0 ]; then echo "pass  $n: $(tail -1 "$OUT/$n.log" | cut -c1-110)"; else bad=1; echo "FAIL  $n"; tail -15 "$OUT/$n.log"; fi
done
exit $bad
