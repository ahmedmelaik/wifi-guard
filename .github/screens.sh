#!/usr/bin/env bash
# Runs on the emulator: real use of the release build, then the sample screens in three looks.
set -euo pipefail
mkdir -p screens

# The emulator's own launcher sometimes stops responding, and its dialog would cover the app.
# Our own app is checked for this in the log below.
adb shell settings put global hide_error_dialogs 1
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS

# The live scan uses the shrunk release build, because that is what people install.
SIGNER=$(ls -d "$ANDROID_HOME"/build-tools/*/ | sort -V | tail -1)apksigner
keytool -genkeypair -keystore test.jks -storepass android -alias test -keyalg RSA -validity 2 -dname CN=test
"$SIGNER" sign --ks test.jks --ks-pass pass:android --out release-test.apk \
  app/build/outputs/apk/release/app-release-unsigned.apk
adb install -r release-test.apk

sudo python3 .github/fake_router.py 80 > screens/router.txt 2>&1 &
adb logcat -c
# The emulator reaches this machine at its router's address, so the stand-in is its router.
OK=1
python3 .github/drive.py | tee screens/drive.txt || OK=0
adb logcat -d -b crash | tee screens/crash.txt
adb logcat -d -s WifiGuard:I | tee screens/scan-log.txt
adb logcat -d | grep 'ANR in com.melaik.wifiguard' | tee screens/anr.txt || true
tail -40 screens/router.txt
[ "$OK" = 1 ]
[ ! -s screens/anr.txt ]
grep -q 'zwrt_wlan.set ok denied: .*02:00:00:00:00:15' screens/router.txt
# Its router answers ping. More than four devices would mean empty addresses are counted.
grep -Eq 'ping=[1-9]' screens/scan-log.txt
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
if grep -q FAILURES screens/tests.txt || ! grep -q '^OK' screens/tests.txt || grep -q 'com.melaik.wifiguard' screens/crash.txt; then
  exit 1
fi
