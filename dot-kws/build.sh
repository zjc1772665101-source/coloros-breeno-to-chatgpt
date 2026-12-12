#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
sdk=${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}
jarpath="$sdk/platforms/android-36/android.jar"
d8="$sdk/build-tools/36.0.0/lib/d8.jar"
test -s "$jarpath" && test -s "$d8" || { echo "Set ANDROID_SDK_ROOT (API 36, build-tools 36.0.0)" >&2; exit 1; }
mkdir -p build/payload
cd build
classes=$(mktemp -d ./classes.XXXXXXXX)
trap 'rm -rf -- "$classes"' EXIT
if command -v sha256sum >/dev/null; then check=(sha256sum); else check=(shasum -a 256); fi
fetch() {
    if [ ! -s "$1" ]; then curl -fLsS --retry 2 "$2" -o "$1.part"; mv "$1.part" "$1"; fi
    printf '%s  %s\n' "$3" "$1" | "${check[@]}" -c -
}
release=https://github.com/k2-fsa/sherpa-onnx/releases/download
fetch lib.aar "$release/v1.12.23/sherpa-onnx-1.12.23.aar" 67aa920e08c6fb6d784009ae8c58f8a151c59041bdf77fd90bbbe56eb9522975
fetch model.tar.bz2 "$release/kws-models/sherpa-onnx-kws-zipformer-wenetspeech-3.3M-2024-01-01-mobile.tar.bz2" b812a043aef628a6915f89cb9a94e55f8e87e89ff904b516f822d7e0a3e6de2b
fetch kotlin.jar https://repo.maven.apache.org/maven2/org/jetbrains/kotlin/kotlin-stdlib/2.1.20/kotlin-stdlib-2.1.20.jar 1bcc74e8ce84e2c25eaafde10f1248349cce3062b6e36978cbeec610db1e930a
jar xf lib.aar classes.jar jni/arm64-v8a
tar xjf model.tar.bz2 --strip-components=1
cp tokens.txt ../words.txt jni/arm64-v8a/{libonnxruntime,libsherpa-onnx-jni}.so payload/
cp encoder*int8.onnx payload/encoder.onnx
cp decoder*.onnx payload/decoder.onnx
cp joiner*int8.onnx payload/joiner.onnx
classpath="$jarpath:classes.jar:kotlin.jar"
if command -v cygpath >/dev/null; then classpath="$(cygpath -w "$jarpath");classes.jar;kotlin.jar"; fi
javac --release 11 -encoding UTF-8 -cp "$classpath" -d "$classes" ../DotHangup.java
java -cp "$d8" com.android.tools.r8.D8 --min-api 31 --output payload "$classes"/DotHangup*.class classes.jar kotlin.jar
test -s payload/classes.dex
