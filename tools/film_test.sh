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

# 4) 小窓を隠す許可がない時：映像が見えることを先に知らせる。選べば、作り続ける。小窓を画面の端に隠しても止まらない
fresh; begin --ez pip true; shot 12_cover_pip
over 'ほかのアプリを使う'; shot 13_warn; over 映像が見えてもよい; sleep 2; shot 13_pip_home
other; sleep 4; shot 14_pip_other_app
over 丸いボタン; shot 15_card_making; over 閉じて、ほかのアプリを使う
adb shell input swipe 800 2050 1075 2050 700; sleep 3; shot 15_stashed; [ "$(said 中断)" = 0 ]
wait_for 準備完了 180; sleep 3; shot 16_pip_done
[ "$(said 中断)" = 0 ]; noted 字幕ができました
over 丸いボタン; shot 17_card_done; over 閉じる
film --ei at 0; sleep 2; watch pip
no_crash
# 許可がある時：小窓へ移る間も、文字を打つ間も、動かす間も、向きを変える間も、全画面へ戻る間も、映像を1コマも見せない
grab() { set -- $(adb logcat -d -v raw -s OtojimakuUi | grep -F " 小窓の覆い" | tail -1); adb shell input swipe "$1" "$2" $(($1 - 450)) $(($2 - 900)) 600; } # 黒い小窓を、左上へ動かす
adb shell settings put secure show_ime_with_hard_keyboard 1
fresh; guard; begin --ez pip true
rec veil_leave 9; over 'ほかのアプリを使う'; sleep 3; other; seen veil_leave; shot 18_veil
adb shell am start -W -a android.intent.action.INSERT -t vnd.android.cursor.dir/contact >/dev/null; sleep 1
rec veil_type 9; adb shell input tap 540 955; sleep 3; shot 18_veil_type; key BACK; seen veil_type; [ "$(said 中断)" = 0 ]
fresh; guard; begin --ez pip true
rec veil_home 7; key HOME; seen veil_home; shot 18_veil_home
rec veil_move 6; grab; seen veil_move; shot 18_veil_moved; [ "$(said 中断)" = 0 ]
adb shell cmd media_session dispatch play-pause; sleep 3; shot 18_veil_rest; [ "$(said 中断)" = 1 ]
over 小窓の覆い; shot 18_veil_card; over 続きを作る; sleep 3; [ "$(said 続きから)" = 1 ]
wait_for 準備完了 180; sleep 3; shot 18_veil_done; noted 字幕ができました
fresh; guard; begin --ez pip true; over 'ほかのアプリを使う'; other; sleep 2
rec veil_turn 9; adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 1; sleep 3; shot 18_veil_turn; adb shell settings put system user_rotation 0; seen veil_turn
over 小窓の覆い; shot 18_veil_menu; rec veil_back 8; over 動画の画面に戻る; sleep 4; front | tee shots/front_back.txt; seen veil_back; shot 18_veil_back; grep -q $FILM shots/front_back.txt; [ "$(said 中断)" = 0 ]
wait_for 準備完了 180
adb logcat -d -v raw -s Otojimaku | grep '^小窓' | tee shots/veil_places.txt
python3 tools/check_veil.py shots/veil_*.mp4 | tee shots/veil.txt
# 動画アプリのアイコンから戻った時は、前もって分からないので、一瞬は見えうる。どれだけ見えるかを記録する
fresh; guard; begin --ez pip true; over 'ほかのアプリを使う'; other; sleep 3
rec icon_back 7; film --ez play true; seen icon_back; python3 tools/check_veil.py shots/icon_back.mp4 | tee shots/icon.txt || true; shot 18_icon_back
no_crash

# 5) 小窓にならない時：中断し、戻って再生すると続きから作る。ホームへ出るだけでも中断になる
fresh; begin
key HOME; sleep 4; shot 19_rest_home; [ "$(said 中断)" = 1 ]; volume | tee shots/volume_rest.txt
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
