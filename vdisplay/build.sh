#!/bin/sh
set -eu
cd "$(dirname "$0")"

R8_JAR="${R8_JAR:-C:/Users/Zjc17/.t3/scratch/2026-12-03-ai-8edca001/tools/r8.jar}"
if [ ! -f "$R8_JAR" ]; then
    echo "Missing R8/D8 jar at $R8_JAR. Set R8_JAR=/path/to/r8.jar" >&2
    exit 1
fi

rm -rf build
mkdir -p build
javac --release 11 -d build VDisplayHelper.java
java -cp "$R8_JAR" com.android.tools.r8.D8 --min-api 30 --output build build/VDisplayHelper.class
mv -f build/classes.dex vdisplay.dex
rm -rf build
ls -lh vdisplay.dex
