#!/bin/bash
# usage: load.sh NAME VIEWS [gradle args]: loading times only
N=$1; O=$2; shift 2
B=build; [ -n "$MC" ] && B=build-$MC  # MC=26.3 ./load.sh ... tests that version
E=$(./gradlew compileGametestJava ${MC:+-Pmc=$MC} 2>&1 | grep -E 'error:|symbol|location' | sed 's#.*[\\]##' | cut -c1-200); [ -n "$E" ] && { echo "$E"; exit 1; }
rm -f $B/$N.log
# watchdog: a crash report means that nothing more will come
( for i in $(seq 1 600); do sleep 2; [ -f $B/$N.log ] || continue; grep -qE 'LODTEST.*done|BUILD (SUCC|FAIL)' $B/$N.log && exit; if grep -qE 'Preparing crash report|This crash report has been saved|Failed to start the minecraft server' $B/$N.log; then sleep 6; echo "LODTEST CRASHED, stopped" >> $B/$N.log; powershell -NoProfile -ExecutionPolicy Bypass -File stop-own.ps1; exit; fi; done ) >/dev/null 2>&1 &
W8=$!
timeout ${T:-100} ./run-test.sh $N -Plodtest.only=$O "$@" >/dev/null 2>&1
R=$?; kill $W8 2>/dev/null; [ $R = 124 ] && powershell -NoProfile -ExecutionPolicy Bypass -File stop-own.ps1
grep -E 'LODTEST|error:|BUILD|tile .* failed|AssertionE' $B/$N.log | sed 's/.*LODTEST/LODTEST/' | grep -vE 'farthest|sprite|backend| after 0|saved' | cut -c1-${W:-420} | head -${LINES_MAX:-30}
