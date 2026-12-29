#!/bin/bash
# usage: run-test.sh LOG [gradle args]; prints the interesting lines and builds a contact sheet
B=build; [ -n "$MC" ] && B=build-$MC
L=$B/$1.log; shift; rm -f build/run/clientGameTest/screenshots/*lod-*.png
timeout ${RT:-170} ./gradlew runClientGameTest ${MC:+-Pmc=$MC} "$@" > $L 2>&1; echo "exit $?"
grep -E 'LODTEST|SeedHorizon|Caused|AssertionError|error:|symbol:|BUILD|\[Iris\]|Iris/(WARN|ERROR)' $L | cut -c1-250 | head -${MAX:-40}
ls build/run/clientGameTest/screenshots/*lod-*.png | nl
