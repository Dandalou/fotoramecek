#!/bin/bash
# Spouští se uvnitř emulátoru v CI: instrumentované testy + snímky obrazovek.
set -uo pipefail
API=$1
OUT=emulator-out/api$API
PKG=cz.fotoramecek.debug
ACT=$PKG/cz.fotoramecek.ui.MainActivity
mkdir -p "$OUT"
adb logcat -c || true

./gradlew --no-daemon connectedDebugAndroidTest
TEST_STATUS=$?
cp -r app/build/reports/androidTests/connected "$OUT/test-report" 2>/dev/null || true

shot() { sleep "$2"; adb exec-out screencap -p > "$OUT/$1.png"; }

adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS 2>/dev/null || true


# Fotky do knihovny aplikace (ladicí verze dovoluje run-as).
adb push screens/landscape.jpg /data/local/tmp/landscape.jpg
adb push screens/portrait.jpg /data/local/tmp/portrait.jpg
adb shell chmod 644 /data/local/tmp/landscape.jpg /data/local/tmp/portrait.jpg
adb shell "run-as $PKG sh -c 'mkdir -p files/library && cp /data/local/tmp/landscape.jpg files/library/IMG_1.jpg && cp /data/local/tmp/portrait.jpg files/library/IMG_2.jpg && touch -t 202401010000 files/library/*.jpg && ls -la files/library'"

adb shell am start -W -n $ACT
shot 01-pruvodce 8
adb shell am force-stop $PKG
adb shell am start -W -n $ACT --ez debug_skip_onboarding true
shot 02-prezentace 12
adb shell input tap 300 300
shot 03-ovladani 2
adb shell am start -W -n $ACT --ez open_settings true
shot 04-nastaveni 5
adb shell input swipe 500 1500 500 300 300
shot 05-nastaveni-dole 3

adb logcat -d > "$OUT/logcat.txt" || true
grep -E "FATAL EXCEPTION|AndroidRuntime: Process: $PKG" "$OUT/logcat.txt" > "$OUT/crashes.txt" || true
grep "Fotoramecek" "$OUT/logcat.txt" > "$OUT/app-log.txt" || true
if [ -s "$OUT/crashes.txt" ]; then echo "PÁD APLIKACE:"; cat "$OUT/crashes.txt"; exit 1; fi
exit $TEST_STATUS
