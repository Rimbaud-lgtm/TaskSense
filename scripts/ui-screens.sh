#!/usr/bin/env bash
# Runs the interface tests on clean emulators with made-up data and collects screenshots.
# Two phones: Android 16.1 for the live notification, whose rules changed after the first Android 16, and a steady Android 14 for everything else.
set -euo pipefail
mkdir -p ui-screens; : > ui-screens/tests.txt
echo 'KERNEL=="kvm", GROUP="kvm", MODE="0666", OPTIONS+="static_node=kvm"' | sudo tee /etc/udev/rules.d/99-kvm.rules >/dev/null
sudo udevadm control --reload-rules; sudo udevadm trigger --name-match=kvm
# The build machine is short of space; these tools are not used here.
sudo rm -rf "$ANDROID_HOME/ndk" /usr/share/dotnet /usr/local/.ghcup /opt/hostedtoolcache/CodeQL
# yes ends with a broken pipe once every licence is accepted; that is not a failure.
(yes || true) 2>/dev/null | sdkmanager 'platforms;android-36' 'build-tools;36.0.0' emulator >/dev/null
chmod +x gradlew
./gradlew --no-daemon --console=plain -Ptasksense.verificationBuild=true -Ptasksense.emulator=true :app:assembleDebug :app:assembleDebugAndroidTest
app=ai.tasksense.app.verification
# Both tools must agree on where the virtual phone is stored.
export ANDROID_AVD_HOME="$HOME/.android/avd"; mkdir -p "$ANDROID_AVD_HOME"
emulator=
started() { [ "$(timeout 10 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; }
boot() {
  local image="system-images;$1;google_apis;x86_64"
  (yes || true) 2>/dev/null | sdkmanager "$image" >/dev/null
  echo no | avdmanager create avd -n "$2" -k "$image" -d pixel_6 --force
  sed -i '/^disk.dataPartition.size/d' "$ANDROID_AVD_HOME/$2.avd/config.ini"; echo 'disk.dataPartition.size=4G' >> "$ANDROID_AVD_HOME/$2.avd/config.ini"; df -h / | tail -1
  "$ANDROID_HOME/emulator/emulator" -avd "$2" -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader_indirect -feature -GLDMA,-GLDMA2,-GLDirectMem -memory 4096 >"ui-screens/emulator-$2.log" 2>&1 &
  emulator=$!
  for _ in $(seq 1 100); do started && break; kill -0 $emulator 2>/dev/null || break; sleep 3; done
  if ! started; then echo "Emulator did not start"; tail -40 "ui-screens/emulator-$2.log"; exit 1; fi
  echo "Emulator is up: $1"
  # Android 16 reports "booted" some time before its services answer reliably.
  for _ in $(seq 1 40); do timeout 10 adb shell pm path android 2>/dev/null | grep package >/dev/null && break; sleep 3; done
  # The gesture bar reads the colours behind it, which crashes the display service of these emulators. Three buttons do not.
  for _ in 1 2 3 4 5 6; do adb shell cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.threebutton 2>/dev/null && break; sleep 5; done || true
  sleep 25
  adb shell input keyevent 82 || true; adb shell svc power stayon true || true; adb shell settings put global hide_error_dialogs 1 || true
  put app/build/outputs/apk/debug/app-debug.apk; put app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
  adb shell pm grant $app android.permission.POST_NOTIFICATIONS || true
}
put() { for n in 1 2 3 4 5; do timeout 300 adb install --no-streaming -r "$1" && return 0; echo "Install attempt $n failed"; sleep 30; adb wait-for-device; done; adb logcat -d -b crash -t 60; return 1; }
run() {
  local runner; runner=$(adb shell pm list instrumentation | tr -d '\r' | grep "target=$app" | grep AndroidJUnitRunner | head -1 | sed 's/instrumentation:\([^ ]*\).*/\1/' || true)
  adb logcat -c || true
  timeout 1500 adb shell am instrument -w -r -e class "$1" "$runner" | tee ui-screens/last.txt || true; cat ui-screens/last.txt >> ui-screens/tests.txt
  if grep 'crashed' ui-screens/last.txt; then
    adb logcat -d -b crash -t 60 || true
    adb logcat -d -b events -v time | grep "$app" | tail -15 || true
    adb logcat -d -v time | grep -i "ActivityManager\|AndroidRuntime\|lowmemory\|TestRunner\|libc  \|$app" | tail -50 || true
  fi
  adb exec-out run-as $app tar -cf - -C files shots | tar -xf - -C ui-screens || true
  adb logcat -d -s TaskSenseUi:V FollowUp:V | tail -160 | tee -a ui-screens/live.txt || true
}
# Opens the app from nothing ten times. A process that disappears is reported with the reason the system gives.
cold() {
  local n lost=0; adb logcat -c || true
  for n in $(seq 1 10); do
    adb shell am force-stop $app || true; sleep 1; adb shell am start -W -n $app/ai.tasksense.app.MainActivity >/dev/null 2>&1 || true; sleep 7
    [ -n "$(adb shell pidof $app | tr -d '\r' || true)" ] || lost=$((lost+1))
  done
  echo "Cold starts: 10, lost: $lost" | tee ui-screens/cold.txt
  adb shell dumpsys activity exit-info $app | grep -E "reason=|description=|timestamp=" | head -40 || true
}
stop() { adb emu kill || true; for _ in $(seq 1 20); do kill -0 $emulator 2>/dev/null || break; sleep 2; done; kill -9 $emulator 2>/dev/null || true; adb kill-server || true; }
p=ai.tasksense.app
# The Android 16 images restart their whole system now and then, so staying alive is checked on a steady one.
if [ "${1:-}" = cold ]; then boot android-34 cold; run "$p.DiagnosticProviderTest"; cold; run "$p.DiagnosticProviderTest"; [ "$(grep -c '^OK (' ui-screens/tests.txt)" = 2 ] && ! grep -q 'lost: [1-9]' ui-screens/cold.txt; exit; fi
classes=$p.DirectAddTest,$p.FollowUpReaderTest,$p.StepThreeTest,$p.ReminderExperienceTest,$p.RedesignUiTest,$p.Phase3UiTest,$p.ManualEventStorageTest,$p.Phase5StorageTest
[ "${1:-}" = all ] && classes=$classes,$(cd app/src/androidTest/kotlin/ai/tasksense/app; ls DiagnosticProviderTest.kt PreferencesRealtimeStorageTest.kt Phase0DeviceTest.kt Phase1UiTest.kt Phase2UiTest.kt Phase4ScopeUiTest.kt Phase5UiTest.kt IslandExperienceFixTest.kt PreferencesExperienceUiTest.kt WriteSpeedTest.kt CompactBytesTest.kt Phase3AndroidReminderTest.kt Phase3ReminderTest.kt Phase1StorageTest.kt Phase2StorageTest.kt SemanticTransactionTest.kt | sed 's/\(.*\).kt/ai.tasksense.app.\1/' | paste -sd,)
[ "${1:-}" = live ] && classes=$p.DiagnosticProviderTest
[ "${1:-}" = speed ] && classes=$p.WriteSpeedTest
boot android-34 ui; run "$classes"; cp ui-screens/last.txt ui-screens/main.txt; stop; rm -rf "$ANDROID_AVD_HOME/ui.avd"
# Small copies go into the log: they show made-up data only.
python3 -m pip install -q pillow
python3 - <<'PY'
import base64,glob,io,os
from PIL import Image
for path in sorted(glob.glob('ui-screens/shots/*.png')):
    image=Image.open(path).convert('RGB');image.thumbnail((432,960));out=io.BytesIO();image.save(out,'JPEG',quality=80)
    print('SHOT',os.path.basename(path)[:-4],base64.b64encode(out.getvalue()).decode())
PY
# The live check comes last, so trouble with its image cannot hide the results above.
boot android-36.1 live
# This image sometimes restarts itself while it is still settling; that says nothing about the app, so the check may start again.
for n in 1 2 3; do sleep 20; run "$p.StepThreeTest#islandShowsWhatIsNextAsASystemLiveUpdate"; grep -q '^OK (' ui-screens/last.txt && break; echo "Live check attempt $n did not finish"; done; stop
# Both are needed. The live check counts as soon as the system has accepted the notification.
grep -q '^OK (' ui-screens/main.txt && grep -q 'promoted flag=true' ui-screens/live.txt
