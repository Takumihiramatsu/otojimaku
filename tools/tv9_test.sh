#!/usr/bin/env bash
# Android 9のTV（利用者のTCL C02_2K_GLBと同じ版）で、使える方法だけが出て、動くかを確かめる
set -euxo pipefail
PKG=jp.otojimaku.app
mkdir -p shots; exec > >(tee shots/test.log) 2>&1
eval "$(sed -n '/^shot() {/,/^prepare() {/p' tools/tv_test.sh | sed '$d')"
adb install -r "$1"; adb install -r testapk/player.apk
adb logcat -c
open_app; shot 1_home
tap 準備と確認; shot 2_check
adb shell appops set $PKG SYSTEM_ALERT_WINDOW allow
adb shell cmd notification allow_listener $PKG/$PKG.MediaAccess
open_app; tap 準備と確認; tap '2　動画アプリの再生位置'; sleep 3
adb shell am start -W -n jp.otojimaku.testplayer/.PlayerActivity; sleep 12; shot 3_probe
for i in $(seq 1 45); do adb logcat -d -s Otojimaku | grep -q "調査の結果" && break; sleep 2; done
adb logcat -d -s Otojimaku | grep "調査の結果" | tee shots/probe.txt
grep -q "Android 10から.*再生位置：分かる" shots/probe.txt
open_app; tap 準備と確認; shot 4_result
open_app; shot 5_home; tap スマホで聞き取った字幕を出す; sleep 3; shot 6_receive
ui | grep -o '合言葉 [0-9]* [0-9]*' | head -1
open_app; tap MacをHDMIでつないで見る; shot 7_mac; key BACK
adb logcat -d > shots/logcat.txt; ! grep -E "Process: $PKG|開始できませんでした" shots/logcat.txt   # TV本体のアプリの不具合は数えない
