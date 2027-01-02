#!/usr/bin/env bash
# Android 16のスマホで、音の判定・セリフの認識・先に字幕化・小窓・中断と再開・画面のロック・共有の停止を、実際に動かして確かめる
set -euxo pipefail
. "$(dirname "$0")/film_lib.sh"
boot

# 1) 実際の効果音と日本語のセリフを、Android上で認識できるか
adb install -r testapk/app.apk; adb install -r testapk/test.apk; adb install -r testapk/player.apk
adb shell am instrument -w $PKG.test/androidx.test.runner.AndroidJUnitRunner | tee shots/recognition.txt
adb logcat -d -s RealSoundTest RealSpeechTest | tee -a shots/recognition.txt
grep -q "^OK (5 tests)" shots/recognition.txt
adb shell dumpsys package $PKG | grep -c "android.permission.INTERNET" | tee shots/internet.txt || true; [ "$(cat shots/internet.txt)" = 0 ]  # 音や字幕を外へ出せない

allow

# 1.5) 横向きの全画面で、再生ボタンなどに触れるか。重ねた窓が2枚重なると、Android 12からは、下の動画アプリにタッチが届かなくなる
fresh; app; tap 先に字幕化して見る; sleep 3; film --ez talk true --ez full true --ez play false; sleep 5; shot 02_touch; touches touch_wait
fresh; app; tap 字幕の見た目; tap 特大; key BACK; app; tap 先に字幕化して見る; sleep 3; film --ez talk true --ez full true --ez play false; sleep 5; shot 02_touch_big; touches touch_wait_big
fresh; app; tap 字幕の見た目; tap 中; key BACK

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
film --ei at 0 --ez play true; sleep 9.5; shot 09_watch; touches touch_watch; sleep 42; film --ei at 25 --ez play true; sleep 10
film --ez play false; sleep 1; shot 10_paused; key HOME; sleep 3; shot 11_paused_home   # 止めてほかのアプリへ移ると、字幕は残らない
log plain; python3 tools/check_sync.py shots/plain.log | tee shots/plain.txt
no_crash
# 残した字幕で、準備なしに見る
fresh; adb shell run-as $PKG find . -type f | tee shots/files.txt; [ "$(grep -c '^./no_backup/captions/[0-9]*.oto' shots/files.txt)" = 1 ]
app; tap 残した字幕で見る; tap '試験の作品.*に作成.*' || tap '.*に作成.*'; tap 見る; sleep 4
film --ez talk true --ez full true --ei at 12 --ez play true; sleep 26; log kept; python3 tools/check_sync.py shots/kept.log kept | tee shots/kept.txt
# 字幕を作っていない動画に替えた時：そのことを1回だけ短く知らせて消す。元の作品に戻すと、また字幕が出る
adb logcat -c; film --ez other true; wait_for 'お知らせ：この作品の字幕は、まだ作っていません' 40; sleep 1; shot 11_other_told; adb logcat -c; sleep 8; shot 11_other_quiet
film --ez play false; sleep 3; film --ei at 0 --ez play true; sleep 45; shot 11_other_still
adb logcat -d -v raw -s Otojimaku OtojimakuTest | grep "^お知らせ：\|[A-H]:\|【" | tee shots/other.txt || true; [ ! -s shots/other.txt ]; python3 tools/check_notice.py shots/11_other_told.png shots/11_other_quiet.png shots/11_other_still.png
adb logcat -c; film --ez other false --ei at 12 --ez play true; sleep 20; shot 11_other_back; adb logcat -d -v raw -s OtojimakuTest | tee shots/other_back.txt; grep -q "[A-H]:" shots/other_back.txt
no_crash

# 4) 小窓：ほかのアプリを使っている間も作り続ける。小窓は利用者がそのまま触れて、画面の端へ隠せる。隠しても止まらない
fresh; begin --ez pip true; shot 12_cover_pip
over 'ほかのアプリを使う'; sleep 2; shot 13_pip_home
other; sleep 4; shot 14_pip_other_app
over 丸いボタン; shot 15_card_making; over 閉じて、ほかのアプリを使う
adb shell input swipe 500 2126 1077 2126 700; sleep 3; shot 15_stashed; python3 tools/check_veil.py --most 2 shots/15_stashed.png; [ "$(said 中断)" = 0 ]
wait_for 準備完了 180; sleep 3; shot 16_pip_done
[ "$(said 中断)" = 0 ]; noted 字幕ができました
over 丸いボタン; shot 17_card_done; over 閉じる
film --ei at 0; sleep 2; watch pip
no_crash
# 「次の話へ自動で進める」を許可していても同じ。止めても続きから作れる。全画面に戻すと、黒い画面が出る
fresh; guard; begin --ez pip true
key HOME; sleep 3; shot 18_guard_home; adb shell input swipe 980 2126 3 2126 700; sleep 3; shot 18_guard_stashed; python3 tools/check_veil.py --most 2 shots/18_guard_stashed.png; [ "$(said 中断)" = 0 ]
adb shell cmd media_session dispatch play-pause; sleep 3; shot 18_guard_rest; [ "$(said 中断)" = 1 ]
over 丸いボタン; shot 18_guard_card; over 続きを作る; sleep 3; [ "$(said 続きから)" = 1 ]
rec guard_back 7; film --ez play true; seen guard_back; shot 18_guard_back; [ "$(said 全画面に戻った)" = 1 ]; python3 tools/check_veil.py shots/guard_back.mp4 | tee shots/back.txt || true
wait_for 準備完了 180
no_crash

# 5) 小窓にならない時：中断し、戻って再生すると続きから作る。ホームへ出るだけでも中断になる
fresh; begin
key HOME; sleep 4; shot 19_rest_home; [ "$(said 中断)" = 1 ]; volume | tee shots/volume_rest.txt
other; sleep 6
over 丸いボタン; shot 19_card_rest; over 動画アプリを開く; sleep 3; front | grep -q $FILM
film --ez play true; sleep 5; shot 20_again; [ "$(said 続きから)" = 1 ]
wait_for 準備完了 180; sleep 2; watch rest break
no_crash

# 6) 画面をロックしても、許可のやり直しなしで続きから作る（いつもの許可の画面を使う）
adb shell appops set $PKG PROJECT_MEDIA default; SHARE=1
adb shell locksettings set-pin 1111
unlock() { key SLEEP; sleep 4; key WAKEUP; sleep 2; adb shell wm dismiss-keyguard; sleep 1; adb shell input text 1111; key ENTER; sleep 4; }
fresh; begin; unlock; shot 21_after_lock; [ "$(said 中断)" = 1 ]; [ "$(said 音の受け取りが切れた)" = 0 ]
film --ez play true; sleep 5; shot 22_after_lock_play; [ "$(said 続きから)" = 1 ]
wait_for 準備完了 180; sleep 2; watch lock break
adb shell locksettings clear --old 1111
no_crash

# 7) 「共有を停止」で音の受け取りが切れても、許可し直せば続きから作る。動画アプリは、最初からに戻ってしまった場合
stop_sharing() { # 画面の上の、共有の印を押して止める。印の高さは、画面の向きが変わった直後だけ少し違う
  local y; key HOME; sleep 3
  for y in 30 70 30 70; do adb shell input tap 250 $y; sleep 2; [ -n "$(at '共有を停止')" ] && break; done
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
