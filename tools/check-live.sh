#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
classes=$(mktemp -d)
trap 'rm -rf "$classes"' EXIT
java com.sun.tools.javac.Main -source 17 -target 17 -Xlint:-options -d "$classes" \
    app/src/main/java/com/phoneuse/live/VoiceGate.java \
    app/src/main/java/com/phoneuse/live/LiveTurn.java \
    app/src/test/java/com/phoneuse/live/LiveCoreChecks.java
java -cp "$classes" com.phoneuse.live.LiveCoreChecks
