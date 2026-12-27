#!/bin/sh
# The Android half of the check list, the same way tools/check.sh is the Python half.
# One Gradle command, so configuration happens once and any step failing fails the script.
#
#   sh tools/check-android.sh
#
# Needs a JDK 17+ and the Android SDK; CI gets both from the android workflow.
set -eu

cd "$(dirname "$0")/../android"

# One task per line, in the same order as the CI steps, so a hang names itself here too.
./gradlew --no-daemon spotlessCheck
./gradlew --no-daemon :app:jacocoTestReport
./gradlew --no-daemon :app:lintDebug
./gradlew --no-daemon :app:assembleDebug

# The gate is the ratchet over the merged report, which needs the emulator: it runs in
# coverage-device on every push. A unit-only run here cannot meet it, because the bridge, the
# engine and the model wrappers' success path only exist on a device.
python3 ../android/tools/coverage-summary.py app/build/reports/jacoco/jacocoTestReport/jacocoTestReport.csv
