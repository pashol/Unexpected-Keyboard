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
# The prediction library is slow to build, only do it when it changed.
lib=$out/libjni_latinime.so
if [ ! -e "$lib" ] || [ -n "$(find vendor/latinime/jni -newer "$lib" -type f)" ]; then
  mkdir -p "$out/obj"
  export JAVA_HOME out
  find vendor/latinime/jni -name '*.cpp' | xargs -P "$(nproc)" -I{} sh -c '
    "${CXX:-c++}" -std=c++14 -O2 -fPIC -w \
      -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" \
      -Ivendor/latinime/jni -Ivendor/latinime/jni/src \
      -c "$1" -o "$out/obj/$(echo "$1" | tr / _).o"' sh {}
  "${CXX:-c++}" -shared "$out"/obj/*.o -o "$lib"
fi
rm -f "$out/report.txt"
# Set TYPING_BENCHMARK_PACKS to measure other prediction packs.
if [ -z "${TYPING_BENCHMARK_PACKS:-}" ]; then
  export TYPING_BENCHMARK_PACKS=$out/packs
  rm -rf "$out/packs"; mkdir -p "$out/packs"
  for f in assets/latinime/packs/download/*.dict.gz; do
    name=$(basename "$f" .gz)
    gzip -dc "$f" > "$out/packs/${name#*-}"
  done
fi
TYPING_BENCHMARK_LIB=$out \
TYPING_BENCHMARK_DICTS=$dicts \
TYPING_BENCHMARK_REPORT=$out/report.txt \
  ./gradlew --quiet testDebugUnitTest --rerun --tests '*TypingBenchmarkTest'
cat "$out/report.txt"
