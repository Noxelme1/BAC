# writes down the start commands of the versions given
export GRADLE_OPTS="-Dorg.gradle.jvmargs=-Xmx1200M"
for v in "$@"; do a="-Pmc=$v"; [ $v = 26.4.1 ] && a=; ./gradlew runClientGameTest $a -Pwrite -Plodtest.only=land -Plodtest.cores=2 --console=plain < /dev/null > build/wland.log 2>&1; grep -a 'error:\|symbol:\|no longer fits\|FAILED' build/wland.log | sed 's/^.*seedhorizon.//' | head; done; ./gradlew --stop < /dev/null | tail -1
