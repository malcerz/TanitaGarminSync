#!/usr/bin/env bash
set -euo pipefail
mkdir -p startup-diagnostics
PKG=pl.tanitagarmin.sync
adb install TanitaGarminSync.apk
adb shell pm clear "$PKG"
for MODE in no yes; do
  adb shell am force-stop "$PKG"
  adb shell cmd uimode night "$MODE"
  adb logcat -c
  adb shell am start -W -n "$PKG/.MainActivity" | tee "startup-diagnostics/launch-$MODE.txt"
  sleep 5
  adb logcat -d -b crash > "startup-diagnostics/crash-$MODE.txt"
  adb logcat -d -s TanitaStartup:E AndroidRuntime:E > "startup-diagnostics/startup-$MODE.txt"
  cat "startup-diagnostics/crash-$MODE.txt" "startup-diagnostics/startup-$MODE.txt"
  adb shell pidof "$PKG" | tee "startup-diagnostics/pid-$MODE.txt"
  test -s "startup-diagnostics/pid-$MODE.txt"
  if grep -F 'FATAL EXCEPTION' "startup-diagnostics/crash-$MODE.txt"; then exit 1; fi
  if grep -F 'Material UI' "startup-diagnostics/startup-$MODE.txt"; then exit 1; fi
  if grep -F 'Startup' "startup-diagnostics/startup-$MODE.txt"; then exit 1; fi
  adb shell uiautomator dump /sdcard/tanita-ui.xml
  adb pull /sdcard/tanita-ui.xml "startup-diagnostics/ui-$MODE.xml"
  grep -F 'Tanita Garmin Sync' "startup-diagnostics/ui-$MODE.xml"
  if grep -F 'Kopiuj raport błędu' "startup-diagnostics/ui-$MODE.xml"; then exit 1; fi
  adb shell dumpsys activity activities > "startup-diagnostics/activity-$MODE.txt"
  grep -E 'mResumedActivity|topResumedActivity' "startup-diagnostics/activity-$MODE.txt" | grep -F "$PKG/.MainActivity"
  adb shell screencap -p /sdcard/tanita.png
  adb pull /sdcard/tanita.png "startup-diagnostics/screen-$MODE.png"
done
