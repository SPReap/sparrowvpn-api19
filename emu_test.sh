#!/bin/bash
# usage: emu_test.sh <api>   (run inside the emulator job; sparrow-vpn.apk in the current folder)
# If the SUB_URL secret is set, the app loads it, pings the servers, connects to the fastest one
# and checks the internet through the VPN. The subscription link itself is never written to the results.
API="$1"
PKG=com.sparrow.vpn
OUT="out/api$API"; mkdir -p "$OUT"
HERE=apps/sparrow-vpn/ci

shot() { adb shell screencap -p /data/local/tmp/s.png; adb pull /data/local/tmp/s.png "$OUT/$1.png" > /dev/null 2>&1; }
appfile() { adb shell run-as $PKG cat "/data/data/$PKG/files/$1" 2>/dev/null | tr -d '\r'; }

adb wait-for-device
sleep 5
adb shell input keyevent 82 > /dev/null 2>&1

INSTALL=FAIL
adb install -r sparrow-vpn.apk > "$OUT/install.txt" 2>&1
grep -q Success "$OUT/install.txt" && INSTALL=OK

adb shell am start -n $PKG/.MainActivity > /dev/null
sleep 10
shot 1-start
appfile env.txt > "$OUT/env.txt"
CORE=FAIL; grep -q 'ядро: sing-box' "$OUT/env.txt" && CORE=OK
HELPER=FAIL; grep -q 'помощник: sprhelper' "$OUT/env.txt" && HELPER=OK

AUTO="autotest=SKIP (no SUB_URL secret)"
if [ -n "$SUB_URL" ]; then
  adb shell am start -n $PKG/.MainActivity --es sub "'$SUB_URL'" --ez autotest true > /dev/null
  SHOT2=0
  for i in $(seq 1 90); do
    sleep 2
    adb shell uiautomator dump /data/local/tmp/ui.xml > /dev/null 2>&1
    adb shell cat /data/local/tmp/ui.xml 2> /dev/null > ui.xml
    XY=$(python3 $HERE/tap_vpn_ok.py ui.xml)
    if [ -n "$XY" ]; then
      [ $SHOT2 = 0 ] && { shot 2-vpn-dialog; SHOT2=1; }
      adb shell input tap $XY
    fi
    appfile autotest.txt | grep -q '^RESULT' && break
  done
  sleep 2
  shot 3-after-test
  appfile autotest.txt > "$OUT/autotest.txt"
  AUTO=$(grep '^RESULT' "$OUT/autotest.txt" | sed 's/^RESULT //')
  [ -z "$AUTO" ] && AUTO="autotest=NO RESULT (timeout)"
  adb shell ls /sys/class/net 2>&1 | tr -d '\r' > "$OUT/net-interfaces.txt"
fi
appfile core.log > "$OUT/core.log"
appfile helper.log > "$OUT/helper.log"
appfile vpn-diag.txt > "$OUT/vpn-diag.txt"
adb logcat -d -s AndroidRuntime:E ActivityManager:W > "$OUT/logcat-errors.txt" 2>&1

echo "RESULT api=$API | install=$INSTALL core=$CORE helper=$HELPER | $AUTO" | tee "$OUT/results.txt"
