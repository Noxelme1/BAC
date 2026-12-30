#!/bin/bash
# chunks.sh 1.21.1|1.21.11 NAME [gradle args]: how fast the game makes new chunks, with a sum of what came out. JARS = more mods for 1.21.11.
# Waits while the user plays anything or memory is short.
until powershell -NoProfile -File build/idle.ps1 | tr -d '\r' | awk '/^games/{g=$2+0} /^free/{f=$3+0} END{exit !(g==0 && f>4.5)}'; do sleep 60; done
v=$1; N=$2; shift 2; cd ../seedhorizon-$v || exit; [ $v = 1.21.11 ] && set -- "-Ppack=${JARS:-nosuch*.jar}" "$@"
T=${T:-330} bash probe.sh $N -Pprobe.check=chunks -Pprobe.run=$RANDOM -Pprobe.ram=${RAM:-2600M} "$@" > /dev/null; grep -a "PROBE chunks\|PROBE.*failed\|BUILD\|error:\|side by side\|one after" out/$N.log | sed 's/.*PROBE /  /' | cut -c1-260
