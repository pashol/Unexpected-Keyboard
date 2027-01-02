#!/bin/sh
# Measure how well the language being typed is recognized.
#
# Usage: tools/languages_benchmark.sh DIR "LANGS..."
#
# LANGS are the dictionaries to use together, for example "de_CH,en_US fr,it".
# For each dictionary, DIR must contain NAME.dict, as downloaded from
# https://github.com/Julow/Unexpected-Keyboard-dictionaries
# and NAME.txt with one sentence per line, for example from
# https://tatoeba.org/downloads
# LANGUAGES_EXAMPLES might contain texts separated by ";" for which to show the
# suggestions, for example "de_CH,en_US ich habe a meet".
# The report is written to build/languages-benchmark/report.txt.
# Requires a C compiler, a JDK (JAVA_HOME) and the Android SDK (ANDROID_HOME).
set -eu
usage="Usage: $0 DIR \"LANGS...\""
dir=$(cd "${1:?$usage}" && pwd)
languages=${2:?$usage}
cd "$(dirname "$0")/.."
out=$PWD/build/languages-benchmark
mkdir -p "$out"
"${CC:-cc}" -O2 -shared -fPIC \
  -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" -Ivendor/cdict/libcdict \
  vendor/cdict/libcdict/libcdict.c vendor/cdict/java/jni/juloo_cdict_Cdict.c \
  -o "$out/libcdict_java.so"
rm -f "$out/report.txt"
TYPING_BENCHMARK_LIB=$out \
TYPING_BENCHMARK_DICTS=$dir \
LANGUAGES_BENCHMARK=$languages \
LANGUAGES_BENCHMARK_REPORT=$out/report.txt \
  ./gradlew --quiet testDebugUnitTest --rerun --tests '*TypingLanguagesBenchmarkTest'
cat "$out/report.txt"
