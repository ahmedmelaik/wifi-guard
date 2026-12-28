#!/usr/bin/env bash
# Runs on the emulator: a real scan of its network, then the sample screens in three looks.
set -euo pipefail
mkdir -p screens

# The live scan uses the shrunk release build, because that is what people install.
SIGNER=$(ls -d "$ANDROID_HOME"/build-tools/*/ | sort -V | tail -1)apksigner
keytool -genkeypair -keystore test.jks -storepass android -alias test -keyalg RSA -validity 2 -dname CN=test
"$SIGNER" sign --ks test.jks --ks-pass pass:android --out release-test.apk \
  app/build/outputs/apk/release/app-release-unsigned.apk
adb install -r release-test.apk

adb logcat -c
adb shell am start -W -n com.melaik.wifiguard/.MainActivity
sleep 4
adb exec-out screencap -p > screens/live-scanning.png
sleep 50
adb exec-out screencap -p > screens/live-done.png
adb shell uiautomator dump /sdcard/ui.xml && adb pull /sdcard/ui.xml screens/live.xml
adb shell ip -4 addr > screens/network.txt
adb logcat -d -b crash > screens/crash.txt
adb logcat -d -s WifiGuard:I | tee screens/scan-log.txt
# The emulator's network always has these addresses, and its router answers ping.
grep -q 'text="10.0.2.3"' screens/live.xml
grep -q 'text="10.0.2.15"' screens/live.xml
grep -Eq 'ping=[1-9]' screens/scan-log.txt
# Two hosts, the router and the phone. More would mean empty addresses are counted.
grep -q 'devices=4 ' screens/scan-log.txt

adb uninstall com.melaik.wifiguard
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk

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
