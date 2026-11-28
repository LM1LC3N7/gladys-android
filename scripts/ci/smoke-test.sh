#!/usr/bin/env bash
# Emulator smoke test of the real (R8-minified, signed) release APK, on an AOSP
# image WITHOUT Google services:
#   1. installs and cold-starts the launcher activity,
#   2. checks the process survives (no crash, no ANR), including a rotation,
#   3. sends the app to background and checks it holds nothing that drains the
#      battery: no wake lock, no alarm, no job, no running service.
# Usage: scripts/ci/smoke-test.sh path/to/app.apk
set -euo pipefail

APK="$1"
OUT="build/reports/ci/smoke"
mkdir -p "$OUT"
aapt2="$(find "$ANDROID_HOME/build-tools" -name aapt2 | sort -V | tail -1)"
PKG="$("$aapt2" dump packagename "$APK")"
status=0
fail() { echo "::error title=Smoke test::$*"; status=1; }

adb wait-for-device
# shellcheck disable=SC2016 # expanded by the device shell, on purpose
adb shell 'while [ "$(getprop sys.boot_completed)" != "1" ]; do sleep 1; done'
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0

adb install -r "$APK"
adb logcat -c
COMPONENT="$(adb shell cmd package resolve-activity --brief -c android.intent.category.LAUNCHER "$PKG" | tail -1 | tr -d '\r')"
echo "Launching $COMPONENT"
adb shell am start -W -n "$COMPONENT" | tee "$OUT/start.txt"
grep -q "Status: ok" "$OUT/start.txt" || fail "activity did not start"

sleep 20
PID="$(adb shell pidof "$PKG" | tr -d '\r' || true)"
[[ -n "$PID" ]] || fail "process died after start"

# Rotation must not crash (WebView apps commonly break here).
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 1
sleep 5
adb shell settings put system user_rotation 0
sleep 5
[[ -n "$(adb shell pidof "$PKG" | tr -d '\r' || true)" ]] || fail "process died after rotation"

# Background: the app must go quiet.
adb shell input keyevent KEYCODE_HOME
sleep 30
adb shell dumpsys power > "$OUT/power.txt"
adb shell dumpsys alarm > "$OUT/alarm.txt"
adb shell dumpsys jobscheduler "$PKG" > "$OUT/jobs.txt" || true
adb shell dumpsys activity services "$PKG" > "$OUT/services.txt"
adb shell dumpsys meminfo "$PKG" > "$OUT/meminfo.txt" || true
UID_APP="$(adb shell dumpsys package "$PKG" | grep -m1 -o 'userId=[0-9]*' | cut -d= -f2)"
if awk '/^Wake Locks:/{on=1; next} on && /^$/{exit} on' "$OUT/power.txt" | grep -E "uid=${UID_APP}([^0-9]|$)"; then
    fail "wake lock held in background"
fi
if grep -q "$PKG" "$OUT/alarm.txt"; then
    fail "alarm registered by the app (battery drain)"
fi
if grep -qE "JOB #|Pending queue" "$OUT/jobs.txt" && grep -q "$PKG" "$OUT/jobs.txt"; then
    fail "job scheduled by the app"
fi
if grep -q "ServiceRecord" "$OUT/services.txt"; then
    fail "service running in background"
fi

adb logcat -d > "$OUT/logcat.txt"
adb logcat -d -b crash > "$OUT/crash.txt"
if grep -q "$PKG" "$OUT/crash.txt"; then
    fail "crash in logcat (see crash.txt)"
fi
if grep -E "ANR in ${PKG}" "$OUT/logcat.txt"; then
    fail "ANR"
fi
if grep -E "StrictMode policy violation" "$OUT/logcat.txt" | grep -q "$PKG"; then
    echo "::warning title=Smoke test::StrictMode violations logged"
fi

grep -E "TOTAL PSS|TOTAL:" "$OUT/meminfo.txt" | head -2 || true
[[ $status -eq 0 ]] && echo "Smoke test passed on API $(adb shell getprop ro.build.version.sdk | tr -d '\r')"
exit $status
