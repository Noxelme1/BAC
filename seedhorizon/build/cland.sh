# compile for the windowless test and free the memory again
export GRADLE_OPTS="-Dorg.gradle.jvmargs=-Xmx1200M"; bash build/c262.sh gametestClasses 2>&1 | grep -a 'java:' | head; ./gradlew --stop < /dev/null > /dev/null
