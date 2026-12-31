#!/usr/bin/env bash
# Android 16のスマホで、音の判定・セリフの認識・先に字幕化・小窓・中断と再開・画面のロック・共有の停止を、実際に動かして確かめる
set -euxo pipefail
PKG=jp.otojimaku.app; FILM=jp.otojimaku.testplayer
export LC_ALL=C.UTF-8
mkdir -p shots; exec > >(tee shots/test.log) 2>&1
trap 'adb logcat -d > shots/end.txt; grep -A12 "FATAL EXCEPTION" shots/end.txt || true' EXIT   # 失敗した時に、原因を調べられるようにする
ui() { adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1 || true; adb shell cat /sdcard/u.xml; }
shot() { adb exec-out screencap -p > "shots/$1.png"; }
at() { ui | tr '>' '\n' | grep -E "text=\"(✓ )?$1\"" | grep -o 'bounds="[^"]*"' | tail -1 | grep -o '[0-9]*' | tr '\n' ' ' || true; }
tap() { # 文字がぴったり合う所を押す（正規表現）
  local p='' i
  for i in 1 2 3 4 5 6 7 8; do p=$(at "$1"); [ -n "$p" ] && break; sleep 1; done
  [ -n "$p" ] || { shot not_found; return 1; }
  set -- $p; adb shell input tap $((($1 + $3) / 2)) $((($2 + $4) / 2)); sleep 1.5
}
over() { # ほかのアプリの上に重ねたボタンを押す。場所は、試験用の版が知らせる
  local p; p=$(adb logcat -d -v raw -s OtojimakuUi | grep -F " $1" | tail -1); [ -n "$p" ] || { shot not_over; return 1; }
  set -- $p; adb shell input tap "$1" "$2"; sleep 1.5
}
said() { adb logcat -d -v raw -s Otojimaku | grep -c "^$1" || true; }
wait_for() { local i; for i in $(seq 1 "$2"); do [ "$(said "$1")" -ge 1 ] && return 0; sleep 1; done; shot not_said; return 1; }
key() { adb shell input keyevent "$1"; }
app() { adb shell am start -W -f 0x10008000 -n $PKG/.MainActivity >/dev/null; sleep 3; }
film() { adb shell am start -W -n $FILM/.PlayerActivity "$@" >/dev/null; }
front() { adb shell dumpsys activity activities | grep -m1 -E "topResumedActivity|ResumedActivity" | tr -d '\r'; }
volume() { adb shell cmd media_session volume --stream 3 --get 2>/dev/null | grep -o 'volume is [0-9]*' | grep -o '[0-9]*$' || echo 不明; }
fresh() { adb shell am force-stop $PKG; adb shell am force-stop $FILM; adb shell cmd media_session volume --stream 3 --set 9 >/dev/null 2>&1 || true; adb logcat -c; }
no_crash() { adb logcat -d > shots/logcat.txt; ! grep -E "FATAL EXCEPTION|開始できませんでした|Fatal signal .*otojimaku|W Otojimaku: 音の" shots/logcat.txt; }
log() { adb logcat -d -v epoch -s Otojimaku OtojimakuTest OtojimakuPlayer OtojimakuClock > "shots/$1.log"; }
other() { adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.APP_MESSAGING >/dev/null; } # 「設定」は、重ねた表示を隠すので使わない
begin() { # 準備を始めて、黒い画面が出るまで進める
  app; tap 先に字幕化して見る; [ -z "${SHARE:-}" ] || tap 画面を共有; sleep 3
  film --ez talk true --ez full true "$@" --ef speed 1.8 --ei at 0 --ez play true; sleep 8
}
watch() { film --ei at 0 --ez play true; sleep 62; film --ei at 25 --ez play true; sleep 12; log "$1"; python3 tools/check_sync.py "shots/$1.log" ${2:-} | tee "shots/$1.txt"; }

adb wait-for-device; for i in 1 2 3 4 5; do adb root && break; sleep 5; adb wait-for-device; done; sleep 3; adb wait-for-device; adb shell "setprop persist.sys.locale ja-JP; stop; sleep 2; start"; sleep 5; adb wait-for-device
for i in $(seq 1 60); do [ "$(adb shell getprop init.svc.bootanim | tr -d '\r')" = stopped ] && break; sleep 2; done; sleep 15

# 1) 実際の効果音と日本語のセリフを、Android上で認識できるか
adb install -r testapk/app.apk; adb install -r testapk/test.apk; adb install -r testapk/player.apk
adb shell am instrument -w $PKG.test/androidx.test.runner.AndroidJUnitRunner | tee shots/recognition.txt
adb logcat -d -s RealSoundTest RealSpeechTest | tee -a shots/recognition.txt
grep -q "^OK (5 tests)" shots/recognition.txt
adb shell dumpsys package $PKG | grep -c "android.permission.INTERNET" | tee shots/internet.txt || true; [ "$(cat shots/internet.txt)" = 0 ]  # 音や字幕を外へ出せない

adb shell appops set $PKG SYSTEM_ALERT_WINDOW allow; adb shell pm grant $PKG android.permission.RECORD_AUDIO; adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS
adb shell settings put secure immersive_mode_confirmations confirmed; adb shell appops set $PKG PROJECT_MEDIA allow; adb shell cmd notification allow_listener $PKG/$PKG.MediaAccess

# 2) 動画アプリの音と再生位置の確認。自動では動画アプリへ移らない
probe() {
  fresh; app; tap 準備と確認; tap '2　動画アプリの音と再生位置'; sleep 3; shot "01_probe_$1"
  front | grep -q $PKG; tap 自分で開く
  film --ez block "$2"; for i in $(seq 1 90); do [ "$(said 調査の結果)" -ge 1 ] && break; sleep 1; done
  adb logcat -d -v raw -s Otojimaku | grep "調査の結果" | tee "shots/probe_$1.txt"
}
probe allow false; grep -q "音の受け取り：受け取れる 再生位置：分かる" shots/probe_allow.txt
probe block true; grep -q "音の受け取り：受け取れない（再生中なのに無音）" shots/probe_block.txt
no_crash

# 3) 先に字幕化（中断なし）。始めた後も「おとじまく」に残り、動画アプリは自分で開く
fresh; app; tap 設定; shot 02_tune; tap この端末に残す; key BACK; app
shot 03_home; tap 先に字幕化して見る; sleep 4; shot 04_started
front | tee shots/front.txt; grep -q $PKG shots/front.txt
tap 動画アプリを開く; shot 05_choose; tap testplayer; sleep 2; front | grep -q $FILM
fresh; app; tap 先に字幕化して見る; sleep 3
film --ez talk true --ez full true --ef speed 1.0 --ez play true; sleep 6; shot 06_ask_speed
film --ef speed 1.8 --ei at 0; sleep 10; shot 07_cover; volume | tee shots/volume_making.txt
wait_for 準備完了 180; sleep 2; shot 08_ready; volume | tee shots/volume_ready.txt
[ "$(said 中断)" = 0 ]
film --ei at 0 --ez play true; sleep 9.5; shot 09_watch; sleep 52; film --ei at 25 --ez play true; sleep 10
film --ez play false; sleep 1; shot 10_paused; key HOME; sleep 3; shot 11_paused_home   # 止めてほかのアプリへ移ると、字幕は残らない
log plain; python3 tools/check_sync.py shots/plain.log | tee shots/plain.txt
no_crash
# 残した字幕で、準備なしに見る
fresh; adb shell run-as $PKG find . -type f | tee shots/files.txt; [ "$(grep -c '^./no_backup/captions/[0-9]*.oto' shots/files.txt)" = 1 ]
app; tap 残した字幕で見る; tap '試験の作品.*に作成.*' || tap '.*に作成.*'; tap 見る; sleep 4
film --ez talk true --ez full true --ei at 12 --ez play true; sleep 26; log kept; python3 tools/check_sync.py shots/kept.log kept | tee shots/kept.txt
no_crash

# 4) 小窓：「ほかのアプリを使う」を押しても、作り続ける
fresh; begin --ez pip true; shot 12_cover_pip
over 'ほかのアプリを使う'; sleep 2; shot 13_pip_home
other; sleep 4; shot 14_pip_other_app
over 丸いボタン; shot 15_card_making; over 閉じて、ほかのアプリを使う
wait_for 準備完了 180; sleep 3; shot 16_pip_done
[ "$(said 中断)" = 0 ]; adb shell dumpsys notification --noredact | grep -q 字幕ができました
over 丸いボタン; shot 17_card_done; over 閉じる
film --ei at 0; sleep 2; watch pip
no_crash

# 5) 小窓にならない時：中断し、戻って再生すると続きから作る。ホームへ出るだけでも中断になる
fresh; begin
key HOME; sleep 4; shot 18_rest_home; [ "$(said 中断)" = 1 ]; volume | tee shots/volume_rest.txt
other; sleep 6
over 丸いボタン; shot 19_card_rest; over 動画アプリを開く; sleep 3; front | grep -q $FILM
film --ez play true; sleep 5; shot 20_again; [ "$(said 続きから)" = 1 ]
wait_for 準備完了 180; sleep 2; watch rest
no_crash

# 6) 画面をロックしても、許可のやり直しなしで続きから作る（いつもの許可の画面を使う）
adb shell appops set $PKG PROJECT_MEDIA default; SHARE=1
adb shell locksettings set-pin 1111
unlock() { key SLEEP; sleep 4; key WAKEUP; sleep 2; adb shell wm dismiss-keyguard; sleep 1; adb shell input text 1111; key ENTER; sleep 4; }
fresh; begin; unlock; shot 21_after_lock; [ "$(said 中断)" = 1 ]; [ "$(said 音の受け取りが切れた)" = 0 ]
film --ez play true; sleep 5; shot 22_after_lock_play; [ "$(said 続きから)" = 1 ]
wait_for 準備完了 180; sleep 2; watch lock
adb shell locksettings clear --old 1111
no_crash

# 7) 「共有を停止」で音の受け取りが切れても、許可し直せば続きから作る。動画アプリは、最初からに戻ってしまった場合
stop_sharing() { # 画面の上の、共有の印を押して止める。印の高さは、画面の向きが変わった直後だけ少し違う
  local y; key HOME; sleep 3
  for y in 30 70 30 70; do adb shell input tap 190 $y; sleep 2; [ -n "$(at '共有を停止')" ] && break; done
  shot "$1"; tap 共有を停止; wait_for 音の受け取りが切れた 8; sleep 1
}
fresh; begin; stop_sharing 23_chip; adb shell am force-stop $FILM; over 丸いボタン; shot 23_card_cut
over '続ける（もう一度許可する）'; sleep 2; shot 23_ask_again; tap 画面を共有; sleep 3; shot 23_resumed; front | grep -q $PKG
film --ez talk true --ez full true --ef speed 1.8 --ei at 0 --ez play true; sleep 6; shot 24_after_resume; [ "$(said 続きから)" = 1 ]
wait_for 準備完了 180; sleep 2; watch cut cut
# 見ている途中で切れた時
adb logcat -c; film --ei at 5 --ez play true; sleep 3; stop_sharing 25_chip_watch
over 丸いボタン; over '続ける（もう一度許可する）'; sleep 2; tap 画面を共有; sleep 2; adb logcat -c
film --ei at 25 --ez play true; sleep 14; shot 25_watch_again; adb logcat -d -v raw -s OtojimakuTest | tee shots/after_cut.txt; grep -q "看板\|なぎ倒\|風で舞い" shots/after_cut.txt
no_crash; adb shell appops set $PKG PROJECT_MEDIA allow; SHARE=

# 8) 受け取りを禁じているアプリでは理由を伝える。「すぐ見る」と、マイクで聞く方法
fresh; app; tap 先に字幕化して見る; sleep 3; film --ez talk true --ez block true --ez play true; sleep 20; shot 26_blocked
fresh; app; tap すぐ見る; sleep 6; film --ez talk true --ei at 6 --ez play true; sleep 9; shot 27_live
app; ui | grep -o '状態：[^"]*' | tee shots/direct_status.txt; grep -q "動画の音 ■" shots/direct_status.txt
fresh; app; tap ほかの見方; shot 28_other; tap 'マイクで聞く：セリフと効果音'; sleep 20; app; ui | grep -o '状態：[^"]*' | tee shots/mic_status.txt; grep -q "マイク音量" shots/mic_status.txt
fresh; app; tap 準備と確認; tap この端末の速さ; wait_for 性能テスト 90; adb logcat -d -v raw -s Otojimaku | grep 性能テスト | tee shots/speed.txt; grep -q "約.*秒で処理" shots/speed.txt
no_crash
