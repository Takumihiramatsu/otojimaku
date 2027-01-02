#!/usr/bin/env bash
# Android 13のタブレット（1200×1920）で、予約の次の話へ進むかを確かめる。
# 終わりの画面の作りと、再生の情報の出し方は、動画アプリや版で違うので、何通りか試す
set -euxo pipefail
. "$(dirname "$0")/film_lib.sh"
boot; adb shell wm size 1200x1920; adb shell wm density 240; sleep 5
adb install -r testapk/app.apk; adb install -r testapk/player.apk; allow
series() { log "$1"; python3 tools/check_series.py "shots/$1.log" "${@:2}" | tee "shots/$1.txt"; }
two() { # 2件とも作れるまで待つ。$1 名前
  wait_n 準備完了 1 150; rec card_$1 28; wait_n 予約の2件目 1 60; seen card_$1; [ "$(tested もう一度観る)" = 0 ]; [ "$(tested ボタンで次の話へ)" = 1 ]
  wait_n 準備完了 2 150; sleep 2; shot 71_$1; no_crash
}
# カードが押せる
card compose; sleep 8; shot 70_cover; two compose
# カードの中の絵だけが押せる。話の長さと題名は分からない
card image --es info nolength; two image
# 指で触った時だけ動く。再生の情報はいっさい分からない。続けて見ると、それぞれの話の字幕が出る
card touch --es info none; two touch
film --es info none --ei episode 1 --ei at 0 --ef speed 1 --ez play true; sleep 64; film --ei episode 2 --ei at 0 --ef speed 1 --ez play true; sleep 64; series blind 30 1 2 || BAD=1
# 話の長さが分からないまま、動画アプリが自動で次へ進む。2話を1本にまとめない
card compose --es info nolength --ez auto true
wait_n 準備完了 1 150; wait_n 予約の2件目 1 40; wait_n 準備完了 2 150; sleep 2; shot 72_auto
adb logcat -d -v raw -s Otojimaku | grep '^準備完了' | tee shots/auto.txt; [ "$(grep -c '長さ5[5-9]\|長さ6[0-2]' shots/auto.txt)" = 2 ]
no_crash
# 再生の情報をいっさい出さない動画アプリが、終わりの画面を6秒出してから自動で次へ進む。2話を1本にまとめない
card compose --es info none --ei count 6
wait_n 準備完了 1 150; wait_n 予約の2件目 1 40; wait_n 準備完了 2 150; sleep 2; shot 72_count
adb logcat -d -v raw -s Otojimaku | grep '^準備完了' | tee shots/count.txt; [ "$(grep -c '長さ5[0-9]\|長さ6[0-2]' shots/count.txt)" = 2 ]
no_crash
# 「押した」と答えるのに動かない部品：指で触る押し方に切り替える
card lie; two lie
# 小窓の間に終わった時：終わったのか止めただけなのか分からないので知らせる。通知を押すと、終わりの画面を見て、次の話を始め、また小窓に戻る
card compose --es info none --ez pip true; sleep 8; key HOME; sleep 6; shot 73_small; front | grep -v $FILM; over 丸いボタン; shot 73_card; over 閉じて、ほかのアプリを使う
wait_n '記録 小窓の動画が止まった' 1 90; sleep 1; shot 74_stuck; noted 動画が止まっています
adb shell cmd statusbar expand-notifications; sleep 2; shot 75_notice; tap 動画が止まっています; adb shell cmd statusbar collapse; guard
wait_n 準備完了 1 90; wait_n 予約の2件目 1 60; sleep 9; shot 76_small_again; front | grep -v $FILM; no_crash
# ホーム画面に小窓だけがある時：触らずに待つと、自動で次の話へ進み、また小窓に戻る
card compose --ez pip true; sleep 8; key HOME; sleep 4; wait_n 準備完了 1 150; wait_n '記録 次の話が始まらない' 1 40; sleep 3; shot 79_wait; rec auto_next 20
wait_n 予約の2件目 1 40; [ "$(said '記録 手が止まった')" = 1 ]; seen auto_next; sleep 2; shot 79_small; front | grep -v $FILM; wait_n 準備完了 2 150; [ "$(said 中断)" = 0 ]; no_crash
# 小窓になってから20秒も読み込み待ちになった時：中断とみなした後でも、流れ始めたら小窓のまま続ける
card compose --ez pip true --ei lag 20 --ei lagat 9000; sleep 8; key HOME; wait_n 準備完了 1 150; wait_n 予約の2件目 1 60; wait_n '中断 ' 1 60; shot 79_lag; wait_n '続きから' 1 30; sleep 3; shot 79_again
front | grep -v $FILM; wait_n 準備完了 2 150; [ "$(said 中断)" = 1 ]; adb logcat -d -v raw -s Otojimaku | grep '^準備完了' | tee shots/lag.txt; [ "$(grep -c '長さ5[0-9]\|長さ6[0-2]' shots/lag.txt)" = 2 ]; no_crash
# 「押すまで待つ」にした時、押して進める
fresh; app; tap 設定; tap 押すまで待つ; card compose --ez pip true; sleep 8; key HOME; wait_n 準備完了 1 150; wait_n '記録 次の話が始まらない' 1 40; sleep 12; [ "$(said 予約の2件目)" = 0 ]
over 丸いボタン; shot 79_card; over 次の話へ進める; wait_n 予約の2件目 1 40; sleep 8; front | grep -v $FILM; fresh; app; tap 設定; tap 自動で次へ進める
# 部品の名前をいっさい教えない動画アプリ：カードのある右下を触る
card mute; two mute
# 触っても動かない時：進められないので知らせ、理由を画面と記録に書く。利用者が次の話を始めれば、続けて作る
card deaf; wait_n 準備完了 1 150; wait_n '記録 次の話が始まらない' 1 60; sleep 2; shot 77_deaf; noted 2件目を待っています
over 丸いボタン; shot 77_card; over 閉じる
film --ei episode 2 --ei at 0 --ez play true; wait_n 予約の2件目 1 20; wait_n 準備完了 2 150
app; tap 準備と確認; tap うまく動かない時の記録; shot 78_trail
no_crash
python3 tools/check_veil.py shots/card_*.mp4 | tee shots/veil.txt || true
[ -z "${BAD:-}" ]
