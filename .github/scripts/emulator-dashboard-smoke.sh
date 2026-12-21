#!/usr/bin/env sh
set -eu

adb wait-for-device
boot_completed=false
for attempt in $(seq 1 90); do
  if [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]; then
    boot_completed=true
    break
  fi
  sleep 2
done
if [ "$boot_completed" != "true" ]; then
  echo "FAIL: Android emulator did not finish booting within 180 seconds."
  adb logcat -d -v time | tail -n 200 || true
  exit 1
fi

adb shell settings put global window_animation_scale 0 || true
adb shell settings put global transition_animation_scale 0 || true
adb shell settings put global animator_duration_scale 0 || true
APK_PATH="${1:-app/build/outputs/apk/debug/app-debug.apk}"
adb install -r "$APK_PATH"
adb shell pm grant com.personal.aivideostudio android.permission.POST_NOTIFICATIONS || true
adb logcat -c
adb shell am force-stop com.personal.aivideostudio
adb shell am start -W -n com.personal.aivideostudio/.MainActivity

dashboard_ready=false
for attempt in $(seq 1 45); do
  if adb logcat -d -s VCS_DASHBOARD:I | grep -Fq 'Dashboard DOM status: ready=complete;home=true;newProject=true'; then
    dashboard_ready=true
    break
  fi
  sleep 2
done

adb logcat -d -v time > vcs-launch-logcat.txt
if [ "$dashboard_ready" != "true" ]; then
  echo "FAIL: WebView did not confirm the Home Dashboard and New Project control within 90 seconds."
  grep -E 'VCS_DASHBOARD|AndroidRuntime|ANR|not responding|chromium' vcs-launch-logcat.txt | tail -n 200 || true
  adb shell screencap -p /sdcard/vcs-launch-screen.png || true
  adb pull /sdcard/vcs-launch-screen.png vcs-launch-screen.png || true
  exit 1
fi

accessibility_ready=false
for attempt in $(seq 1 10); do
  if timeout 20s adb shell uiautomator dump /sdcard/vcs-launch-window.xml >/dev/null 2>&1 &&
     timeout 15s adb pull /sdcard/vcs-launch-window.xml vcs-launch-window.xml >/dev/null 2>&1 &&
     grep -Eiq 'new project|create a video or photo project' vcs-launch-window.xml; then
    accessibility_ready=true
    break
  fi
  sleep 2
done

adb shell screencap -p /sdcard/vcs-launch-screen.png
adb pull /sdcard/vcs-launch-screen.png vcs-launch-screen.png
adb logcat -d -v time > vcs-launch-logcat.txt
if [ "$accessibility_ready" != "true" ]; then
  echo "FAIL: Dashboard rendered, but its New Project action was not exposed to Android accessibility."
  grep -E 'VCS_DASHBOARD|AndroidRuntime|ANR|not responding|chromium' vcs-launch-logcat.txt | tail -n 200 || true
  cat vcs-launch-window.xml 2>/dev/null || true
  exit 1
fi

if grep -Eiq 'Audio Studio|Privacy note' vcs-launch-window.xml; then
  echo "FAIL: editor controls or privacy footer are visible on the launch screen."
  exit 1
fi

echo "PASS: debug APK booted, rendered Home Dashboard and exposed New Project to Android accessibility."
