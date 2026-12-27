#!/usr/bin/env bash
# TVエミュレーターで、実際に字幕が重なって出ることを確認する。
set -euxo pipefail
PKG=jp.otojimaku.app
mkdir -p shots
exec > >(tee shots/test.log) 2>&1
shot() { adb exec-out screencap -p > "shots/$1.png"; }
ui() { adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb shell cat /sdcard/u.xml; }
overlay_up() { adb shell dumpsys window windows | grep -c "ty=APPLICATION_OVERLAY" ; }

# 1) 実際の音をAndroid上で判定できるか
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w $PKG.test/androidx.test.runner.AndroidJUnitRunner | tee shots/real_sound.txt
adb logcat -d -s RealSoundTest | tee -a shots/real_sound.txt
grep -q "^OK (4 tests)" shots/real_sound.txt
adb uninstall $PKG

# 2) 配布するAPKで画面を確認する
adb install -r otojimaku.apk
adb shell appops set $PKG SYSTEM_ALERT_WINDOW allow
adb shell pm grant $PKG android.permission.RECORD_AUDIO
adb logcat -c
adb shell am start -W -n $PKG/.MainActivity
sleep 4
shot 1_home
CODE=$(ui | grep -oP '合言葉 \K\d{4}')

# 表示テスト → ホーム画面へ移動しても重なって見えるか
adb shell input keyevent DPAD_CENTER
sleep 1
adb shell input keyevent HOME
sleep 6
shot 2_overlay_on_home
[ "$(overlay_up)" -ge 1 ]

# スマホからの受信
adb shell am start -W -n $PKG/.MainActivity
sleep 2
adb shell input keyevent DPAD_DOWN
adb shell input keyevent DPAD_CENTER
sleep 2
adb shell input keyevent HOME
sleep 1
for i in 1 2 3 4; do timeout 5 adb shell "echo -n 'OTO1|$CODE|thunder,2,0;rain,1,1;m_scary,1,0' | timeout 1 nc -u 127.0.0.1 48710" </dev/null || true; done
shot 3_received
[ "$(overlay_up)" -ge 1 ]
sleep 5
shot 3b_cleared_after_signal_stops

# マイク＋音の認識が落ちずに動き続けるか
adb shell am start -W -n $PKG/.MainActivity
sleep 2
adb shell input keyevent DPAD_DOWN
adb shell input keyevent DPAD_CENTER
sleep 8
shot 4_mic
ui | grep -o '状態：[^"]*' | tee shots/mic_status.txt
grep -q "マイク音量" shots/mic_status.txt
adb shell dumpsys activity services $PKG | grep -q "isForeground=true"
adb logcat -d > shots/logcat.txt
! grep -E "FATAL EXCEPTION|音の認識を開始できませんでした" shots/logcat.txt
