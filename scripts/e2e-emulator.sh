#!/usr/bin/env bash
set -euo pipefail
fixture_apk="$1"
result_dir="$PWD/e2e-results"
mkdir -p "$result_dir"
collect_diagnostics() {
  adb logcat -d -t 4000 -v threadtime > "$result_dir/logcat.txt" 2>&1 || true
  adb pull /sdcard/Android/data/com.naryo.debloater/files/e2e "$result_dir/screenshots" >/dev/null 2>&1 || true
  adb shell dumpsys activity services com.naryo.debloater > "$result_dir/services.txt" 2>&1 || true
}
trap collect_diagnostics EXIT
adb wait-for-device
adb root
adb wait-for-device
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
adb install -r "$fixture_apk"
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell pm grant com.naryo.debloater android.permission.POST_NOTIFICATIONS
adb shell pm grant com.naryo.debloater moe.shizuku.manager.permission.API_V23
native_dir="$(mktemp -d)"
# Use the official release starter and server; no fake Binder or test-only application service.
unzip -j "$fixture_apk" 'lib/x86_64/*.so' -d "$native_dir"
adb shell mkdir -p /data/local/tmp/debloater-e2e-shizuku
adb push "$native_dir/." /data/local/tmp/debloater-e2e-shizuku/ >/dev/null
adb shell chmod 755 /data/local/tmp/debloater-e2e-shizuku/libshizuku.so
manager_apk="$(adb shell pm path moe.shizuku.privileged.api | sed -n 's/^package://p' | head -1 | tr -d '\r')"
[[ -n "$manager_apk" ]]
# Match wireless/USB ADB users: run Shizuku as shell, not as Root.
adb unroot
adb wait-for-device
[[ "$(adb shell id -u | tr -d '\r')" == 2000 ]]
adb shell "LD_LIBRARY_PATH=/data/local/tmp/debloater-e2e-shizuku /data/local/tmp/debloater-e2e-shizuku/libshizuku.so --apk=$manager_apk" > "$result_dir/shizuku-start.txt" 2>&1
ready=false
for attempt in $(seq 1 30); do
  if adb shell pidof shizuku_server | tr -d '\r' | grep -q '[0-9]'; then ready=true; break; fi
  sleep 1
done
[[ "$ready" == true ]]
adb logcat -c
adb shell am instrument -w -r com.naryo.debloater.test/com.naryo.debloater.DebloaterE2ERunner | tee "$result_dir/instrumentation.txt"
grep -F 'DEBLOATER_E2E_PASS' "$result_dir/instrumentation.txt"
grep -F 'INSTRUMENTATION_CODE: -1' "$result_dir/instrumentation.txt"
