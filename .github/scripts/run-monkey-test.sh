#!/usr/bin/env bash
set -euo pipefail

apk_path="app/build/outputs/apk/release/app-x86_64-release.apk"
if [ ! -f "$apk_path" ]; then
  echo "Expected GeckoView x86_64 release APK not found: $apk_path" >&2
  find app/build/outputs/apk -type f -name '*.apk' -print >&2 || true
  exit 1
fi

adb install -r "$apk_path"
adb logcat -c
adb shell am start -W -n com.cainarifactory.kinderbrowser/.MainActivity
sleep 10
adb shell pidof com.cainarifactory.kinderbrowser >/dev/null

# Keep the 500-event stress scenario inside the app on the -gpu off CI emulator.
monkey_seed=1797208729686
if adb shell monkey -p com.cainarifactory.kinderbrowser -s "$monkey_seed" --throttle 250 --ignore-timeouts --pct-syskeys 0 --pct-appswitch 0 --pct-nav 0 --pct-majornav 0 --pct-touch 70 --pct-motion 30 -v 500 2>&1 | tee monkey-test.log; then
  monkey_status=0
else
  monkey_status=$?
fi

adb logcat -d -t 3000 -v threadtime > logcat.log

if [ "$monkey_status" -ne 0 ]; then
  echo "Android Monkey exited with status $monkey_status" >&2
  exit "$monkey_status"
fi

if grep -qE '// CRASH:|// NOT RESPONDING: com\.cainarifactory\.kinderbrowser|\*\* Monkey aborted due to error\.' monkey-test.log; then
  echo 'Android Monkey detected a crash, ANR, or aborted execution' >&2
  exit 1
fi

if grep -qE 'ANR in com\.cainarifactory\.kinderbrowser|FATAL EXCEPTION' logcat.log; then
  echo 'Logcat detected an app ANR or fatal exception' >&2
  exit 1
fi

if ! grep -q '^Events injected: 500$' monkey-test.log; then
  echo 'Android Monkey did not inject all 500 events' >&2
  exit 1
fi

adb shell pidof com.cainarifactory.kinderbrowser >/dev/null
