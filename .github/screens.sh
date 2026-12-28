#!/usr/bin/env bash
# Runs on the emulator: a real scan of its network, then the sample screens in three looks.
set -euo pipefail
mkdir -p screens
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk

adb logcat -c
adb shell am start -W -n com.melaik.wifiguard/.MainActivity
sleep 4
adb exec-out screencap -p > screens/live-scanning.png
sleep 40
adb exec-out screencap -p > screens/live-done.png
adb shell uiautomator dump /sdcard/ui.xml && adb pull /sdcard/ui.xml screens/live.xml
adb shell ip -4 addr > screens/network.txt
adb logcat -d -b crash > screens/crash.txt

run_tests() {
  adb shell am instrument -w -e prefix "$1-" \
    com.melaik.wifiguard.test/androidx.test.runner.AndroidJUnitRunner | tee -a screens/tests.txt
}
run_tests light
adb shell cmd uimode night yes
run_tests dark
adb shell cmd uimode night no
adb shell cmd locale set-app-locales com.melaik.wifiguard --locales ar
run_tests arabic

adb pull /sdcard/Android/data/com.melaik.wifiguard/files/. screens/
if grep -q FAILURES screens/tests.txt || ! grep -q '^OK' screens/tests.txt || [ -s screens/crash.txt ]; then
  exit 1
fi
