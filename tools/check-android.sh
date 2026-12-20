#!/bin/sh
# The Android half of the check list, the same way tools/check.sh is the Python half.
# One Gradle command, so configuration happens once and any step failing fails the script.
#
#   sh tools/check-android.sh
#
# Needs a JDK 17+ and the Android SDK; CI gets both from the android workflow.
set -eu

cd "$(dirname "$0")/../android"

./gradlew --no-daemon \
    spotlessCheck \
    :app:jacocoTestReport \
    :app:lintDebug \
    :app:assembleDebug

# The coverage gate is the one line that is not on yet: the suite has to reach 100% first.
python3 ../android/tools/coverage-summary.py app/build/reports/jacoco/jacocoTestReport/jacocoTestReport.csv
