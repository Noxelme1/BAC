#!/bin/bash
# usage: um.sh NAME MODSDIR [args]: finished jar for 26.3 with a copy of the user's mods and settings
rm -f build-26.3/user/screenshots/*elytra*.png
timeout ${T:-112} ./gradlew runFinished -Pmc=26.3 -PextraMods=$2 -PtestApi=0.170.0+26.3 -PfinishedDir=user -Plodtest.only=${ONLY:-elytraown} -Plodtest.wait=1.7 -Plodtest.full=true -Plodtest.mine=true "${@:3}" > build/$1.log 2>&1; R=$?
[ $R = 124 ] && powershell -NoProfile -ExecutionPolicy Bypass -File stop-own.ps1
echo rc $R; grep -E 'LODTEST|BUILD|NTSTATUS|AssertionE' build/$1.log | cut -c1-${W:-220}
