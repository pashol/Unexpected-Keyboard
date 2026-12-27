#!/bin/sh
# Measure the quality of the suggestions with real dictionaries.
#
# Usage: tools/typing_benchmark.sh DICTS_DIR
#
# DICTS_DIR must contain de_CH.dict and en_US.dict, as downloaded from
# https://github.com/Julow/Unexpected-Keyboard-dictionaries
# The report is written to build/typing-benchmark/report.txt.
# Requires a C compiler, a JDK (JAVA_HOME) and the Android SDK (ANDROID_HOME).
set -eu
dicts=$(cd "${1:?Usage: $0 DICTS_DIR}" && pwd)
cd "$(dirname "$0")/.."
out=$PWD/build/typing-benchmark
mkdir -p "$out"
"${CC:-cc}" -O2 -shared -fPIC \
  -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" -Ivendor/cdict/libcdict \
  vendor/cdict/libcdict/libcdict.c vendor/cdict/java/jni/juloo_cdict_Cdict.c \
  -o "$out/libcdict_java.so"
rm -f "$out/report.txt"
TYPING_BENCHMARK_LIB=$out \
TYPING_BENCHMARK_DICTS=$dicts \
TYPING_BENCHMARK_REPORT=$out/report.txt \
  ./gradlew --quiet testDebugUnitTest --rerun --tests '*TypingBenchmarkTest'
cat "$out/report.txt"
