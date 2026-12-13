#!/usr/bin/env bash
set -euo pipefail

adb install -r app/build/outputs/apk/debug/app-debug.apk
adb logcat -c
adb shell am start -W -n com.cainarifactory.kinderbrowser/.MainActivity
sleep 2

# Keep the 500-event stress scenario reproducible across CI runs.
monkey_seed=1797208729686
if adb shell monkey -p com.cainarifactory.kinderbrowser -s "$monkey_seed" --throttle 100 --pct-syskeys 0 --pct-appswitch 0 --pct-nav 10 --pct-touch 65 --pct-motion 25 -v 500 2>&1 | tee monkey-test.log; then
  monkey_status=0
else
  monkey_status=$?
fi

adb logcat -d -t 2000 -v threadtime > logcat.log

if [ "$monkey_status" -ne 0 ]; then
  echo "Android Monkey exited with status $monkey_status" >&2
  exit "$monkey_status"
fi

if grep -qE '// CRASH:|// NOT RESPONDING:|ANR in|\*\* Monkey aborted due to error\.' monkey-test.log; then
  echo 'Android Monkey detected a crash, ANR, or aborted execution' >&2
  exit 1
fi

if ! grep -q '^Events injected: 500$' monkey-test.log; then
  echo 'Android Monkey did not inject all 500 events' >&2
  exit 1
fi

adb shell pidof com.cainarifactory.kinderbrowser >/dev/null
