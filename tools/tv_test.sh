#!/usr/bin/env bash
# TVエミュレーターで、音の判定・セリフの認識・重ね表示が実際に動くことを確認する。
set -euxo pipefail
PKG=jp.otojimaku.app
mkdir -p shots
exec > >(tee shots/test.log) 2>&1
shot() { adb exec-out screencap -p > "shots/$1.png"; }
ui() { adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb shell cat /sdcard/u.xml; }
down() { for i in $(seq 1 "$1"); do adb shell input keyevent DPAD_DOWN; done; }
key() { for k in "$@"; do adb shell input keyevent "$k"; done; }
open_app() { adb shell am start -W -f 0x10008000 -n $PKG/.MainActivity; sleep 3; } # 毎回、先頭のボタンから始める
tap() { # 文字がぴったり合うボタンを押す。画面が出るまで少し待つ
  local p='' i
  for i in 1 2 3 4 5 6; do
    ui > shots/ui.xml || true
    p=$(tr '>' '\n' < shots/ui.xml | grep -F "text=\"$1\"" | grep -o 'bounds="[^"]*"' | head -1 | grep -o '[0-9]*' | tr '\n' ' ' || true)
    [ -n "$p" ] && break
    sleep 1
  done
  [ -n "$p" ] || { shot "tap_not_found"; return 1; }
  set -- $p; adb shell input tap $((($1 + $3) / 2)) $((($2 + $4) / 2))
}
prepare() { adb install -r "$1"; adb shell appops set $PKG SYSTEM_ALERT_WINDOW allow; adb shell pm grant $PKG android.permission.RECORD_AUDIO; }
no_crash() { adb logcat -d > shots/logcat.txt; ! grep -E "FATAL EXCEPTION|開始できませんでした|Fatal signal|W Otojimaku: 音の" shots/logcat.txt; }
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

# 2) TV単体（otojimaku-android.apk）
prepare dist/otojimaku-android.apk
adb logcat -c
open_app
shot 1_tv_home
key DPAD_CENTER; sleep 1; key HOME; sleep 6
shot 2_demo

# 性能テスト
open_app
key DPAD_DOWN DPAD_CENTER
for i in $(seq 1 40); do adb logcat -d -s Otojimaku | grep -q "性能テスト" && break; sleep 2; done
sleep 1
shot 3_speed
adb logcat -d -s Otojimaku | tee shots/speed.txt
grep -q "約.*秒で処理しました" shots/speed.txt
key BACK

# マイク＋効果音＋セリフが、ほかの画面を開いていても動き続けるか
open_app
down 7; key DPAD_CENTER
sleep 1; key HOME; sleep 1
shot 4_preparing
sleep 20
adb shell dumpsys activity services $PKG | grep -q "isForeground=true"
open_app
shot 5_listening
ui | grep -o '状態：[^"]*' | tee shots/mic_status.txt
grep -q "マイク音量" shots/mic_status.txt
! grep -E "開始できません|準備" shots/mic_status.txt
no_crash

# 3) スマホからの受信
down 9; key DPAD_CENTER; sleep 3
CODE=$(ui | grep -oP '合言葉 \K\d{4} \d{4}' | tr -d ' ')
key HOME; sleep 1
send 00000000 'T|1|1|0|合言葉が違う字幕（出てはいけない）'
send "$CODE" 'T|2|1|0|字幕のない動画でも、セリフが読めるようになりました'
send "$CODE" 'T|3|0|-1|えっ、本当に'
send "$CODE" 'S|thunder,2,0;water>rain,1,0'
shot 6_received
sleep 9
shot 7_cleared
no_crash

# 3.5) 動画アプリの音と再生位置を受け取れるかの調査（受け取りを許すアプリと、禁じるアプリ）
adb install -r testapk/player.apk
adb shell appops set $PKG PROJECT_MEDIA allow
adb shell cmd notification allow_listener $PKG/$PKG.MediaAccess
probe() { # 名前 再生アプリへの指定
  adb shell am force-stop $PKG; adb shell am force-stop jp.otojimaku.testplayer
  adb logcat -c
  open_app
  down 12; shot "9_probe_$1_button"; key DPAD_CENTER; sleep 4
  adb shell am start -W -n jp.otojimaku.testplayer/.PlayerActivity --ez block "$2"; sleep 15
  shot "9_probe_$1"
  for i in $(seq 1 45); do adb logcat -d -s Otojimaku | grep -q "調査の結果" && break; sleep 2; done
  adb logcat -d -s Otojimaku | grep "調査の結果" | tee "shots/probe_$1.txt"
  shot "9_probe_$1_result"
}
probe allow false
grep -q "音の受け取り：受け取れる 再生位置：分かる（1分.*位置の移動：できる 早送り：できる アプリ：jp.otojimaku.testplayer" shots/probe_allow.txt
probe block true
grep -q "音の受け取り：受け取れない（再生中なのに無音） 再生位置：分かる" shots/probe_block.txt
no_crash

# 3.7) 先に字幕化：動画アプリの音を1.8倍で受け取り、等速で見る時に、映像に合わせて出るか
adb install -r testapk/app.apk   # 字幕を出した時刻を知らせる、試験用の版
adb shell appops set $PKG SYSTEM_ALERT_WINDOW allow; adb shell pm grant $PKG android.permission.RECORD_AUDIO
adb shell appops set $PKG PROJECT_MEDIA allow; adb shell cmd notification allow_listener $PKG/$PKG.MediaAccess
player() { adb shell am start -W -n jp.otojimaku.testplayer/.PlayerActivity "$@" >/dev/null; }
adb shell am force-stop $PKG; adb shell am force-stop jp.otojimaku.testplayer
adb shell media volume --stream 3 --set 9 || true
adb logcat -c
open_app; down 4; key DPAD_CENTER; sleep 1; shot 9_keep_dialog; key BACK   # 作った字幕を、この端末に残す
open_app; down 2; shot 10_prepare_button; key DPAD_CENTER; sleep 6
player --ez talk true --ef speed 1.0 --ez play true; sleep 6; shot 11_ask_speed
player --ef speed 1.8 --ei at 0; sleep 14; shot 12_cover
adb shell media volume --stream 3 --get | tee shots/volume_prepare.txt || true
for i in $(seq 1 90); do adb logcat -d -s Otojimaku | grep -q "準備完了" && break; sleep 2; done
sleep 2; shot 13_ready
adb shell media volume --stream 3 --get | tee shots/volume_ready.txt || true
player --ez play true; sleep 9.5; shot 14_watch; sleep 42; shot 15_exchange; sleep 10
player --ei at 25 --ez play true; sleep 12        # 途中へ移る
adb logcat -d -v epoch -s Otojimaku OtojimakuTest OtojimakuPlayer OtojimakuClock > shots/prepare.log
python3 tools/check_sync.py shots/prepare.log | tee shots/sync.txt
no_crash
# 残した字幕で、準備なしに見られるか。残すのは、バックアップされない場所の1つのファイルだけか
adb shell am force-stop $PKG; adb shell am force-stop jp.otojimaku.testplayer
adb shell run-as $PKG find . -type f | tee shots/files.txt
[ "$(grep -c '^./no_backup/captions/[0-9]*.oto' shots/files.txt)" = 1 ]
adb logcat -c
open_app; down 3; shot 18_kept_button; key DPAD_CENTER; sleep 1; shot 19_kept_list
key DPAD_CENTER; sleep 1; shot 20_kept_item; tap 見る; sleep 4
player --ez talk true --ei at 12 --ez play true; sleep 10; shot 21_kept_watch; sleep 16
adb logcat -d -v epoch -s Otojimaku OtojimakuTest OtojimakuPlayer OtojimakuClock > shots/kept.log
python3 tools/check_sync.py shots/kept.log kept | tee shots/kept.txt
no_crash
adb shell am force-stop $PKG; adb shell am force-stop jp.otojimaku.testplayer # 字幕が変わり続けると、画面の文字を読み取れない
open_app; tap '残した字幕で見る（1作品）'; sleep 1; shot 22_delete_list; tap すべて消す; sleep 1; tap 消す; sleep 1
[ -z "$(adb shell run-as $PKG ls no_backup/captions)" ]
# 受け取りを禁じているアプリでは、理由を伝えて終わるか
adb shell am force-stop $PKG; adb shell am force-stop jp.otojimaku.testplayer
adb logcat -c; open_app; down 2; key DPAD_CENTER; sleep 4
player --ez talk true --ez block true --ez play true; sleep 20; shot 16_blocked
# 直接受け取り、聞きながら出す
adb shell am force-stop $PKG; adb shell am force-stop jp.otojimaku.testplayer
open_app; down 6; key DPAD_CENTER; sleep 8
player --ez talk true --ei at 6 --ez play true; sleep 9; shot 17_live
open_app; ui | grep -o '状態：[^"]*' | tee shots/direct_status.txt
grep -q "動画の音 ■" shots/direct_status.txt
no_crash
adb uninstall $PKG

# 4) 軽量版が起動するか
prepare dist/otojimaku-tv-light.apk
adb logcat -c
open_app
shot 8_light_home
# 帯の色と透過を、リモコンだけで変えられるか
down 20; key DPAD_UP DPAD_UP DPAD_UP; ui | grep -o '字幕の帯： 黒・透過50%' | head -1; key DPAD_CENTER; sleep 1; shot 23_band
key DPAD_RIGHT DPAD_RIGHT DPAD_CENTER; sleep 1            # 紺
key DPAD_DOWN DPAD_DOWN DPAD_CENTER DPAD_CENTER; sleep 1  # 濃くする
shot 24_band_navy
ui | grep -o '紺・透過30%' | head -1
open_app; key DPAD_CENTER; sleep 1; key HOME; sleep 6; shot 25_navy_demo
no_crash
