#!/bin/bash
# probe.sh NAME [gradle args]: opens the test client, prints what it says. Logs hold a login name only, but are filtered anyway.
timeout 60 python port/port.py < /dev/null; N=$1; shift; mkdir -p out
timeout ${T:-420} ./gradlew runProbe --console=plain "$@" > out/$N.log 2>&1 < /dev/null; echo "exit $?"
grep -a "PROBE\|SeedHorizon\|seedhorizon\|Caused\|Exception\|Mixin.*\(ERROR\|FATAL\)\|BUILD" out/$N.log | grep -avi "token\|uuid\|Command Line\|Setting user" | cut -c1-${W:-330} | awk '!s[$0]++' | head -${MAX:-25}
