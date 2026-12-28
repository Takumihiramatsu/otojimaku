#!/usr/bin/env bash
# TVエミュレーターで、音の判定・セリフの認識・重ね表示が実際に動くことを確認する。
set -euxo pipefail
PKG=jp.otojimaku.app
mkdir -p shots
exec > >(tee shots/test.log) 2>&1
shot() { adb exec-out screencap -p > "shots/$1.png"; }
ui() { adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb shell cat /sdcard/u.xml; }
key() { for k in "$@"; do adb shell input keyevent "$k"; done; }
open_app() { adb shell am start -W -n $PKG/.MainActivity; sleep 2; }
prepare() { adb install -r "$1"; adb shell appops set $PKG SYSTEM_ALERT_WINDOW allow; adb shell pm grant $PKG android.permission.RECORD_AUDIO; }
no_crash() { adb logcat -d > shots/logcat.txt; ! grep -E "FATAL EXCEPTION|開始できませんでした|Fatal signal" shots/logcat.txt; }
mkdir -p /tmp/send && javac -encoding UTF-8 -d /tmp/send app/src/main/java/jp/otojimaku/core/*.java tools/SendTest.java
send() { # 合言葉 内容
  local d; d=$(java -Dfile.encoding=UTF-8 -Dsun.jnu.encoding=UTF-8 -cp /tmp/send SendTest "$1" "$2")
  timeout 5 adb shell "echo $d | base64 -d | timeout 1 nc -u 127.0.0.1 48710" </dev/null || true
}
export LC_ALL=C.UTF-8

# 1) 実際の効果音と日本語のセリフを、Android上で認識できるか
adb install -r testapk/app.apk
adb install -r testapk/test.apk
adb shell am instrument -w $PKG.test/androidx.test.runner.AndroidJUnitRunner | tee shots/recognition.txt
adb logcat -d -s RealSoundTest RealSpeechTest | tee -a shots/recognition.txt
grep -q "^OK (5 tests)" shots/recognition.txt
adb uninstall $PKG

# 2) TV用アプリ
prepare dist/otojimaku-tv.apk
adb logcat -c
open_app; sleep 2
shot 1_tv_home
CODE=$(ui | grep -oP '合言葉 \K\d{4} \d{4}' | tr -d ' ')
key DPAD_CENTER; sleep 1; key HOME; sleep 6
shot 2_demo
open_app
key DPAD_DOWN DPAD_CENTER; sleep 3; key HOME; sleep 1
send 00000000 'T|1|1|0|合言葉が違う字幕（出てはいけない）'
send "$CODE" 'T|2|1|0|字幕のない動画でも、セリフが読めるようになりました'
send "$CODE" 'T|3|0|-1|えっ、本当に'
send "$CODE" 'S|thunder,2,0;rain,1,1;m_scary,1,0'
shot 3_received
sleep 9
shot 4_cleared
no_crash
adb uninstall $PKG

# 3) スマホ用アプリ：マイク＋効果音＋セリフが動き続けるか
prepare dist/otojimaku-sumaho.apk
adb logcat -c
open_app; sleep 2
shot 5_sumaho_home
key DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_CENTER
sleep 25
shot 6_sumaho_listening
ui | grep -o '状態：[^"]*' | tee shots/mic_status.txt
grep -q "マイク音量" shots/mic_status.txt
! grep -E "開始できません|準備中" shots/mic_status.txt
adb shell dumpsys activity services $PKG | grep -q "isForeground=true"
no_crash
