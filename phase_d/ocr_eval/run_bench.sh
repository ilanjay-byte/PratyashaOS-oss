#!/usr/bin/env bash
# One OCR_BENCH run on the attached phone, waiting for DONE or a process crash.
# Usage: run_bench.sh <run-name> <rec: mobile|en|server> <accel: CPU|XNNPACK|NNAPI|NNAPI_FP16> [ids-csv] [fixed: none|det|both]
set -u
run=$1; rec=$2; accel=$3; ids=${4:-}; fixed=${5:-none}
pid=$(adb shell pidof com.agentos.app | tr -d '\r')
adb logcat -c
extra=(); [ -n "$ids" ] && extra=(--es ids "$ids")
adb shell am broadcast -p com.agentos.app -a com.agentos.app.debug.FROZEN_REPLAY \
  --es run "$run" --es config OCR_BENCH --es rec "$rec" --es accel "$accel" --es fixed "$fixed" "${extra[@]}" >/dev/null
while true; do
  sleep 5
  if adb logcat -d -s FrozenReplay | grep -q "DONE run=$run "; then echo "DONE $run"; exit 0; fi
  if adb logcat -d | grep -q "Fatal signal.*pid $pid (com.agentos.app)"; then
    echo "CRASH $run: $(adb logcat -d | grep -m1 'Fatal signal' | sed 's/.*F libc *: //')"; exit 2
  fi
  now=$(adb shell pidof com.agentos.app | tr -d '\r')
  if [ -n "$pid" ] && [ "$now" != "$pid" ]; then echo "PROCESS RESTARTED during $run (was $pid, now $now)"; exit 3; fi
done
