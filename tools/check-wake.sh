#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
for voice in slt rms kal; do
    i=0
    for phrase in "hey malz" "hey malz" "hey malz" "hey malz" "hey malz" "hey John" "good evening" "whatever" "hello" "hello there" "hey Siri" "open the door" "no thanks" "malz"; do
        case "$i" in
            1) tempo=0.95 ;;
            2) tempo=1.05 ;;
            3) tempo=0.92 ;;
            4) tempo=1.11 ;;
            *) tempo=1 ;;
        esac
        ffmpeg -v error -f lavfi -i "flite=text=$phrase:voice=$voice" -af "atempo=$tempo" -ar 16000 -f s16le "$tmp/$voice$i.raw"
        i=$((i+1))
    done
done
java com.sun.tools.javac.Main -source 17 -target 17 -Xlint:-options -d "$tmp" \
    app/src/main/java/com/phoneuse/live/VoiceGate.java tools/WakeProbe.java
java -cp "$tmp" WakeProbe "$tmp"
