#!/usr/bin/env bash
# Android 16のスマホで、音の判定・セリフの認識・先に字幕化・小窓・中断と再開・画面のロック・共有の停止を、実際に動かして確かめる
set -euxo pipefail
. "$(dirname "$0")/film_lib.sh"
boot

# 1) 実際の効果音と日本語のセリフを、Android上で認識できるか
adb install -r testapk/app.apk; adb install -r testapk/test.apk; adb install -r testapk/player.apk
allow

# 1.5) 横向きの全画面で、再生ボタンなどに触れるか。重ねた窓が2枚重なると、Android 12からは、下の動画アプリにタッチが届かなくなる
fresh; app; tap 先に字幕化して見る; sleep 3; film --ez talk true --ez full true --ez play false; sleep 5; shot 02_touch; touches touch_wait
fresh; app; tap 字幕の見た目; tap 特大; key BACK; app; tap 先に字幕化して見る; sleep 3; film --ez talk true --ez full true --ez play false; sleep 5; shot 02_touch_big; touches touch_wait_big
app; tap 字幕の見た目; tap 中; key BACK

