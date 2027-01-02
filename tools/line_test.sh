#!/usr/bin/env bash
# Android 16のスマホで、字幕づくりの予約（最大3件）を、実際に動かして確かめる
set -euxo pipefail
. "$(dirname "$0")/film_lib.sh"
boot
adb install -r testapk/app.apk; adb install -r testapk/player.apk; allow
adb shell pm set-app-links-allowed --user 0 --package $FILM true; adb shell pm set-app-links-user-selection --user 0 --package $FILM true film.example # 試験用のリンクを、試験用の動画アプリで開く
share() { adb shell "am start -W -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT '$1' -n $PKG/.MainActivity" >/dev/null; sleep 2; }
link() { adb shell am start -W -a android.intent.action.VIEW -d "https://film.example/play/$1" -p $FILM >/dev/null; }
files() { adb shell run-as $PKG find no_backup -name '*.oto' | grep -c oto || true; }
series() { log "$1"; python3 tools/check_series.py "shots/$1.log" "${@:2}" | tee "shots/$1.txt"; }

# 1) 連続ドラマを3件。終わり際に止めると次の話へ進まないアプリ。小窓のまま、ほかのアプリを使っている間に続けて作る。次の話で等速に戻っても、速さを戻す
fresh; guard; app; shot 30_home; tap 予約して続けて作る; tap 3件; shot 31_line_three; tap この順に作り始める; sleep 3; shot 32_started; front | grep -q $PKG
film --ez talk true --ez full true --ez pip true --ei series 3 --ez fragile true --ez slow true --ef speed 1.8 --ei at 0 --ez play true; sleep 8; shot 33_cover
over 'ほかのアプリを使う'; sleep 2; other; sleep 2
wait_n 予約の2件目 1 120; sleep 6; shot 34_second; front | grep -v $FILM; app; shot 34_home; tap 予約; shot 34_line; other
wait_n 予約の3件目 1 120; wait_n 準備完了 3 120; sleep 3; shot 35_all_done
[ "$(said 中断)" = 0 ]; noted 3件の字幕ができました; [ "$(files)" = 3 ]
over 丸いボタン; shot 36_card_done; over 閉じる
# 続けて見ると、それぞれの話の字幕に替わる。見終わった字幕は消える
film --ei episode 1 --ei at 0 --ef speed 1 --ez play true; sleep 188; shot 37_watched; series series 5 1 2 3
app; tap 停止する; sleep 2; [ "$(files)" = 0 ]
no_crash

# 2) 別々の作品をリンクで3件。黒い画面のままなら自動で開き、ほかのアプリを使っている間は、押すまで待つ
fresh; guard; share '試験の作品 第1話 https://film.example/play/1'; share '試験の作品 第2話 https://film.example/play/2?at=20'; share 'https://film.example/play/3?at=20'; shot 40_line_links
share 'https://film.example/play/4'; shot 41_full; tap 閉じる; tap この順に作り始める; sleep 3; shot 42_started; tap 1件目を開く; sleep 3; front | grep -q $FILM
film --ef speed 1.8 --ei at 0; sleep 10; shot 43_cover
wait_n 予約の2件目 1 120; sleep 5; shot 44_second; front | grep -q $FILM; adb logcat -d -v raw -s Otojimaku | grep '^予約の2件目 位置[0-3]\.'
over 'ほかのアプリを使う'; sleep 2; other
wait_n 準備完了 2 120; sleep 10; shot 45_ask; front | grep -v $FILM; noted 3件目を待っています; volume | tee shots/volume_ask.txt
over 丸いボタン; shot 46_card_ask; over 3件目を開く; sleep 5; front | grep -q $FILM; wait_n 予約の3件目 1 10; sleep 3; shot 47_third
wait_n 準備完了 3 120; sleep 2; link 3; sleep 62; link 1; sleep 62; series links 5 3 1
no_crash

# 3) どの話も題名と長さが同じで、エンディングを飛ばすアプリ。どの話の字幕かは、音で選ぶ
fresh; app; tap 予約して続けて作る; tap 2件; shot 49_line_permit; tap この順に作り始める; shot 49_permit; tap 許可なしで作り始める; sleep 3
film --ez talk true --ez full true --ei series 2 --ez same true --ez skipend true --ef speed 1.8 --ei at 0 --ez play true
wait_n 予約の2件目 1 120; wait_n 準備完了 2 120; sleep 2; shot 50_two_done
film --ei episode 2 --ei at 0 --ef speed 1 --ez play true; sleep 62; series same 17 2
no_crash

# 4) 自動では次の話へ進まない動画アプリ。終わりの画面の「次のエピソード」のカードを、黒い画面のまま代わりに押す。その間も、映像を見せない
card compose; wait_n 準備完了 1 120; rec veil_next 25; wait_n 予約の2件目 1 60; seen veil_next; [ "$(tested ボタンで次の話へ)" = 1 ]
adb logcat -d -v raw -s Otojimaku | grep '^予約の2件目 位置[0-3]\.'; python3 tools/check_veil.py shots/veil_next.mp4 | tee shots/veil.txt
wait_n 準備完了 2 120; sleep 2; shot 55_two_done
# 通信が遅く、次の話の出だしで8秒待たされても、中断のままにならない。小窓の間は、カードが出ない。手が止まったら、全画面に戻して次を始め、また小窓にして、使っていたアプリに戻す。小窓を端へ隠していたら、同じ端へ隠し直す
card compose --ez pip true --ei lag 8; sleep 8; over 'ほかのアプリを使う'; sleep 3; other; adb shell input swipe 500 2126 1077 2126 700; sleep 3; shot 56_stashed; python3 tools/check_veil.py --most 2 shots/56_stashed.png
wait_n 準備完了 1 120; wait_n '記録 次の話が始まらない' 1 60; sleep 2; shot 56_ask; noted 2件目を待っています
for i in 1 2 3 4 5; do adb shell input tap 540 1300; sleep 2.5; done; [ "$(said '記録 手が止まった')" = 0 ] # 触っている間は、割り込まない
wait_n 予約の2件目 1 40; wait_n '小窓を端へ隠し直した 1' 1 40; [ "$(tested 読み込み終わり)" = 1 ]; [ "$(tested ボタンで次の話へ)" = 1 ]; shot 57_small_again; python3 tools/check_veil.py --most 2 shots/57_small_again.png; [ "$(said 元のアプリに戻した)" = 1 ]; front | tee shots/front.txt; grep -qi messag shots/front.txt
wait_n 準備完了 2 120; [ "$(said 中断)" = 0 ]; app; tap 準備と確認; tap うまく動かない時の記録; shot 58_trail; tap 閉じる
no_crash

# 5) 次の作品が始まらない時は知らせる。残りをやめて、できた字幕で見る。3で残った、題名と長さが同じ字幕とも取り違えない
fresh; app; tap 予約して続けて作る; tap 2件; tap この順に作り始める; tap 許可なしで作り始める; sleep 3
film --ez talk true --ez full true --ei series 1 --ef speed 1.8 --ei at 0 --ez play true
wait_n 準備完了 1 120; sleep 46; shot 60_ask_next; noted 2件目を待っています
over 丸いボタン; shot 61_card_next; app; shot 61_home_next; film; sleep 2; over 丸いボタン; over 残りはやめて、できた字幕で見る; sleep 3; shot 62_enough
film --ei at 0 --ef speed 1 --ez play true; sleep 40; series enough 17 1
no_crash
