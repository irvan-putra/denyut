#!/usr/bin/env bash
# Runs the instrumented tests on the emulator, with a real model file when one was fetched.
#
# The emulator action runs each line of its script separately, so this lives in a file: a `cd` or
# a variable set on one line would not survive to the next.
set -euo pipefail

cd "$(dirname "$0")/../.."
./gradlew --no-daemon installDebug

model="$HOME/.cache/denyut/models/model.litertlm"
if [ -n "${MODEL_BYTES:-}" ] && [ -f "$model" ]; then
  adb push "$model" /data/local/tmp/model.litertlm
  adb shell run-as com.vanipy.denyut mkdir -p files
  adb shell run-as com.vanipy.denyut cp /data/local/tmp/model.litertlm files/model.litertlm
  adb shell run-as com.vanipy.denyut ls -l files/model.litertlm
  adb shell df -h /data | tail -1
  adb shell rm -f /data/local/tmp/model.litertlm
fi

start=$(date +%s)
cd android
./gradlew --no-daemon connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.modelFile=/data/data/com.vanipy.denyut/files/model.litertlm \
  -Pandroid.testInstrumentationRunnerArguments.modelBytes="${MODEL_BYTES:-}" \
  -Pandroid.testInstrumentationRunnerArguments.modelSha256="${MODEL_SHA256:-}"
echo "instrumented seconds: $(( $(date +%s) - start ))"
