#!/usr/bin/env bash
# Runs the instrumented tests on the emulator, with a real model file when one was fetched.
#
# The emulator action runs each line of its script in its own shell, so the whole job lives in this
# file: a `cd` or a variable set on one line would not survive to the next.
set -euo pipefail

root="$(cd "$(dirname "$0")/../.." && pwd)"
model="$HOME/.cache/denyut/models/model.litertlm"

cd "$root/android"
./gradlew --no-daemon installDebug

if [ -n "${MODEL_BYTES:-}" ] && [ -f "$model" ]; then
  adb push "$model" /data/local/tmp/model.litertlm
  adb shell run-as com.vanipy.denyut mkdir -p files/local-model
  adb shell run-as com.vanipy.denyut cp /data/local/tmp/model.litertlm \
    files/local-model/gemma3-270m-it-q8.litertlm
  adb shell run-as com.vanipy.denyut ls -l files/local-model/gemma3-270m-it-q8.litertlm
  adb shell df -h /data | tail -1
  adb shell rm -f /data/local/tmp/model.litertlm
fi

start=$(date +%s)
./gradlew --no-daemon connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.modelFile=/data/data/com.vanipy.denyut/files/local-model/gemma3-270m-it-q8.litertlm \
  -Pandroid.testInstrumentationRunnerArguments.modelBytes="${MODEL_BYTES:-}" \
  -Pandroid.testInstrumentationRunnerArguments.modelSha256="${MODEL_SHA256:-}"
echo "instrumented seconds: $(( $(date +%s) - start ))"

# What the test printed goes to logcat, not to Gradle's output.
adb logcat -d -s TestRunner:I System.out:I 2>/dev/null | grep -E "MODEL_LOAD_MS|ANSWER=" | tail -5 || true
adb logcat -d 2>/dev/null | grep -E "MODEL_LOAD_MS|MODEL_ANSWER_MS" | tail -5 || true
