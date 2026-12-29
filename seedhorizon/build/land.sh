#!/bin/bash
# land.sh NAME [java options]: works out land without a window (LandBench). MC=26.2. First: ./gradlew runClientGameTest -Pmc=… -Pwrite -Plodtest.only=land
N=$1; shift; V=${MC:-26.2}; mkdir -p build/run/land
J=$(ls -d /c/Program\ Files/Java/jdk-25*/bin/java.exe | tail -1)
at=$(grep '^"@' build/run-$V.args | tr -d '"'); grep -v '^"@\|^"-Xmx\|^"-Dfabric.client.gametest"' build/run-$V.args > build/run/land/args
R="$(pwd -W)"; cd build/run/land
timeout -k 5 ${T:-150} "$J" -XX:+UseSerialGC "$at" "$@" -Xmx${HEAP:-900M} @args < /dev/null > "$R/build/$N.log" 2>&1 &
wait $!; echo "exit $?"; cd "$R"; grep -a 'LODTEST\|Exception\|Error\|Caused' build/$N.log | grep -v "Error loading class" | sed "s,.*STDOUT\]: ,," | cut -c1-420 | head -${MAX:-40}
