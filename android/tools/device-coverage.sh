#!/bin/sh
# Instrumented coverage: the half of the app no JVM test can reach.
#
# PythonBridge, LocalGemma$LitertEngine and the success path of ModelFile's two public wrappers
# exist only on a device: an interpreter, an engine with native methods, and a real 304 MB model
# file. The JVM report cannot see any of them, so this run writes its execution data on the device
# and :app:mergedCoverageReport adds it to the unit tests' coverage.
#
# One class per instrument session on purpose: a class that cannot pass in a headless job must not
# throw away the coverage the others earned.
#
# Invoked as one line by android-emulator-runner (it splits `script` on newlines):
#   script: sh android/tools/device-coverage.sh
set -u

root="$(cd "$(dirname "$0")/../.." && pwd)"
model="$HOME/.cache/denyut/models/model.litertlm"
cd "$root/android" || exit 1

# A dependency fetch that fails is not a test that failed, and it used to arrive as one.
# chaquopy's Python build packs are resolved from Maven inside the test JVM, and when that fetch
# failed the job reported "no coverage report ... the unit tests did not run" and sent the next
# reader after a coverage gap that did not exist (29 December 2026: 128 unit tests, every one an
# unexplained MavenArtifactFetcher IOException). The retry is here, where the resolution happens,
# and it says which status code it got, the way bidik's unit-check does.
gradle_with_retry() {
  log=$(mktemp)
  attempt=1
  code=unknown
  while [ "$attempt" -le 3 ]; do
    if ./gradlew --no-daemon "$@" >"$log" 2>&1; then
      cat "$log"
      rm -f "$log"
      return 0
    fi
    cat "$log"
    code=$(grep -oE 'status code: [0-9]{3}|HTTP [0-9]{3}|response status of [0-9]{3}|\b429\b' "$log" \
      | grep -oE '[0-9]{3}' | head -n 1 || true)
    if [ -z "$code" ] && ! grep -qE 'Could not (resolve|GET|HEAD|download)|Could not determine the dependencies|MavenArtifactFetcher' "$log"; then
      rm -f "$log"
      return 1
    fi
    echo "::warning::dependency resolution failed with HTTP ${code:-unknown} on attempt ${attempt} of 3"
    attempt=$((attempt + 1))
    [ "$attempt" -le 3 ] && sleep $((attempt * 20))
  done
  rm -f "$log"
  echo "::error::the tests could not run: dependency resolution failed with HTTP ${code:-unknown} after 3 attempts, so nothing was measured." >&2
  return 1
}

gradle_with_retry -PdeviceCoverage assembleDebug assembleDebugAndroidTest || exit 1
adb install -r app/build/outputs/apk/debug/app-debug.apk || exit 1
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk || exit 1

# The same file the android-test job hands over, put where the app looks for it. ModelLoadTest
# skips without it (Assume), so a run that lost the model would still be green and would measure
# nothing of the success path - the size and hash are passed on so the test can check them.
set --
if [ -n "${MODEL_BYTES:-}" ] && [ -f "$model" ]; then
  adb push "$model" /data/local/tmp/model.litertlm || exit 1
  adb shell run-as com.vanipy.denyut mkdir -p files/local-model || exit 1
  adb shell run-as com.vanipy.denyut cp /data/local/tmp/model.litertlm \
    files/local-model/gemma3-270m-it-q8.litertlm || exit 1
  adb shell run-as com.vanipy.denyut ls -l files/local-model/gemma3-270m-it-q8.litertlm || exit 1
  adb shell df -h /data | tail -1 || true
  adb shell rm -f /data/local/tmp/model.litertlm || true
  set -- -e modelFile /data/data/com.vanipy.denyut/files/local-model/gemma3-270m-it-q8.litertlm \
    -e modelBytes "$MODEL_BYTES" -e modelSha256 "${MODEL_SHA256:-}"
else
  # Not a warning: without the model, ModelLoadTest skips on Assume and the success path of the
  # two ModelFile wrappers - the reason this job exists - goes unmeasured while everything stays
  # green. A coverage run that measured nothing must not look like one that did.
  echo "no model file in this job: the success path cannot be measured, refusing to report a number" >&2
  exit 1
fi

mkdir -p app/build/device-coverage
failed=""
for cls in PythonBridgeTest LitertEngineTest ModelLoadTest LocalModelImportTest; do
  adb shell am instrument -w \
    -e class "com.vanipy.denyut.$cls" \
    -e coverage true \
    -e coverageFile "/data/data/com.vanipy.denyut/files/$cls.ec" \
    "$@" \
    com.vanipy.denyut.test/androidx.test.runner.AndroidJUnitRunner > "/tmp/$cls.log" 2>&1 || true
  echo "== $cls"
  # A failing class is a failing job: the .ec files still get pulled and the merged report still
  # gets built, but the run ends non-zero. A coverage job that stays green over a class reporting
  # failures is the green nobody should trust.
  if grep -qE "FAILURES!!!|Tests run: [0-9]+,  Failures: [1-9]" "/tmp/$cls.log"; then
    failed="$failed $cls"
  fi
  grep -E "Tests run:|^OK \(|INSTRUMENTATION_CODE|INSTRUMENTATION_STATUS: class=" "/tmp/$cls.log" | head -40 || true
  tail -40 "/tmp/$cls.log" || true
  # The app writes the file into its own data dir (/sdcard is not writable for it on API 34), and
  # it comes out through run-as on the debuggable build.
  adb exec-out run-as com.vanipy.denyut cat "files/$cls.ec" > "app/build/device-coverage/$cls.ec" 2>/dev/null || true
  ls -l "app/build/device-coverage/$cls.ec" || true
done

# Both reports from the same run: the merged one the gate reads, and the unit-only one the
# diagnostics read beside it. Without the second, the unit half of the comparison has nothing
# to compare and the run cannot say what the device added.
gradle_with_retry :app:jacocoTestReport :app:mergedCoverageReport || exit 1

if [ -n "$failed" ]; then
  echo "instrumented classes failed:$failed" >&2
  exit 1
fi
