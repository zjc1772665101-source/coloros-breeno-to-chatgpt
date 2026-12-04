#!/bin/sh
set -eu

source_dir=$(CDPATH= cd -- "$(dirname "$0")" && pwd)
if [ -n "${R8_JAR:-}" ]; then
    if [ ! -f "$R8_JAR" ]; then echo "R8_JAR not found: $R8_JAR" >&2; exit 1; fi
elif [ -z "${D8_BIN:-}" ]; then
    for sdk in "${ANDROID_SDK_ROOT:-}" "${ANDROID_HOME:-}"; do
        [ -n "$sdk" ] || continue
        for candidate in "$sdk"/build-tools/*/lib/d8.jar; do
            [ ! -f "$candidate" ] || R8_JAR=$candidate
        done
        [ -z "${R8_JAR:-}" ] || break
    done
fi
if [ -z "${R8_JAR:-}" ]; then
    D8_BIN=${D8_BIN:-d8}
    command -v "$D8_BIN" >/dev/null 2>&1 || {
        echo "D8 not found. Set R8_JAR or D8_BIN, or install Android SDK build-tools." >&2
        exit 1
    }
fi

# Keep the build on the destination filesystem for the final atomic rename.
work_dir=$(mktemp -d "$source_dir/.build.XXXXXXXX")
trap 'rm -rf -- "$work_dir"' EXIT
trap 'exit 1' INT TERM
mkdir "$work_dir/classes"
javac --release 11 -encoding UTF-8 -d "$work_dir/classes" "$source_dir/VDisplayHelper.java"
if [ -n "${R8_JAR:-}" ]; then
    java -cp "$R8_JAR" com.android.tools.r8.D8 --min-api 30 --output "$work_dir" "$work_dir"/classes/*.class
else
    "$D8_BIN" --min-api 30 --output "$work_dir" "$work_dir"/classes/*.class
fi
test -s "$work_dir/classes.dex"
mv -f -- "$work_dir/classes.dex" "$source_dir/vdisplay.dex"
ls -lh "$source_dir/vdisplay.dex"
