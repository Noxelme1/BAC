#!/bin/bash
# Translates and compiles. Shows the errors only.
timeout 60 python port/port.py < /dev/null || exit 1
./gradlew compileJava compileProbeJava --console=plain -q > port/out.txt 2>&1 < /dev/null; r=$?
grep -a "error:\|symbol:\|went wrong\|What\|FAILURE" port/out.txt | sed 's/^.*dev.seedhorizon.//' | cut -c1-230 > port/err.txt
grep -c "error:" port/err.txt; exit $r
