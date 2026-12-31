#!/usr/bin/env bash
# Android 16のスマホで、アプリの案内どおりに「制限付き設定」を解除して許可できるか、帯の色と透過を変えられるかを確かめる
set -euxo pipefail
PKG=jp.otojimaku.app
mkdir -p shots; exec > >(tee shots/test.log) 2>&1
ui() { adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1 || true; adb shell cat /sdcard/u.xml; }
shot() { adb exec-out screencap -p > "shots/$1.png"; }
at() { ui | tr '>' '\n' | grep -E "(text|content-desc)=\"(✓ )?$1\"" | grep -o 'bounds="[^"]*"' | tail -1 | grep -o '[0-9]*' | tr '\n' ' ' || true; }
tap() { # 文字がぴったり合う所を押す（正規表現）
  local p='' i
  for i in 1 2 3 4 5 6 7 8; do p=$(at "$1"); [ -n "$p" ] && break; sleep 1; done
  [ -n "$p" ] || { shot not_found; return 1; }
  set -- $p; adb shell input tap $((($1 + $3) / 2)) $((($2 + $4) / 2)); sleep 2
}
see() { local i; for i in 1 2 3 4 5 6 7 8; do [ -n "$(at "$1")" ] && return 0; sleep 1; done; shot not_seen; return 1; }
back() { adb shell input keyevent BACK; sleep 2; }
home() { adb shell am start -W -f 0x10008000 -n $PKG/.MainActivity; sleep 3; }

adb wait-for-device; for i in 1 2 3 4 5; do adb root && break; sleep 5; adb wait-for-device; done; sleep 3; adb wait-for-device; adb shell "setprop persist.sys.locale ja-JP; stop; sleep 2; start"; sleep 5; adb wait-for-device
for i in $(seq 1 60); do [ "$(adb shell getprop init.svc.bootanim | tr -d '\r')" = stopped ] && break; sleep 2; done; sleep 15
adb install -r "$1"
# Chromeでダウンロードして入れた時と同じ状態にする
adb shell appops set $PKG ACCESS_RESTRICTED_SETTINGS deny
adb shell pm grant $PKG android.permission.RECORD_AUDIO; adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS
adb shell locksettings set-pin 1111
adb logcat -c

# 1) 重ねて表示：断られる → 案内 → 解除 → オン → 表示テストが始まる
home; shot 01_home
tap 準備と確認; shot 01_check; tap '1　字幕を動画に重ねる'; shot 02_ask
tap '設定を開く'; shot 03_list
back; see 'まだオンになっていません'; shot 04_not_yet          # 何もせずに戻った時
tap '出ていない'; tap '設定を開く'
tap 'おとじまく'; shot 05_switch
tap '他のアプリの上に重ねて表示できるようにする'; see 'アプリはアクセスを拒否されました'; shot 06_refused
tap '閉じる'; back; back; tap '出た'; see '「制限付き設定」を解除します'; shot 07_unlock
tap 'アプリ情報を開く'; shot 08_info
tap 'その他のオプション'; shot 09_menu
tap '制限付き設定を許可'; shot 10_confirm
if [ -z "$(at 'アプリ情報')" ]; then adb shell input text 1111; adb shell input keyevent ENTER; sleep 3; fi
shot 11_unlocked; adb shell appops get $PKG | grep RESTRICTED | tee shots/unlocked.txt; grep -q allow shots/unlocked.txt
back; see 'もう一度「おとじまく」をオンにします'; shot 12_again
tap '設定を開く'; tap 'おとじまく'; tap '他のアプリの上に重ねて表示できるようにする'; shot 13_on
back; back; sleep 2; shot 14_demo
adb shell dumpsys activity services $PKG | grep -q "isForeground=true"
sleep 22

# 2) 通知へのアクセス：解除した後なので、すぐにオンにできる
home; tap 先に字幕化して見る; shot 15_listener_ask
tap '設定を開く'; shot 16_listener
tap '通知へのアクセスを許可'; shot 17_listener_confirm
tap '許可'; shot 18_listener_on
back; sleep 2; shot 19_projection
back

# 2.5) 予約の次の話へ進める許可（ユーザー補助）
home; tap 準備と確認; tap '3　次の話へ自動で進める（予約を使う時だけ）'; shot 19_guard_ask; tap '設定を開く'; shot 19_guard_list
tap 'おとじまく'; shot 19_guard_page
tap '.*おとじまく.*(使用|を使う).*'; shot 19_guard_confirm; tap '許可'; shot 19_guard_on
adb shell settings get secure enabled_accessibility_services | tee shots/guard.txt; grep -q PipGuard shots/guard.txt
back; back; sleep 1; shot 19_guard_done; see '次の話へ進められるようになりました'; tap 閉じる; see 済み

# 3) 画面と、字幕の見た目
home; tap ほかの見方; shot 20_other; back
tap 設定; shot 20_tune; tap '＋ 遅く'; tap '＋ 遅く'; see '0.2秒 遅く'; shot 21_shift; tap '− 早く'; tap '− 早く'; see 自動のまま; back
tap 字幕の見た目; shot 21_look
tap 白; shot 22_white; tap 紺; tap '− 濃く'; tap '− 濃く'; tap '− 濃く'; tap '− 濃く'; see '20%'; tap 大; tap 右上; shot 23_navy
tap 黒; for i in 1 2 3; do tap '＋ 薄く'; done; see '50%'; tap 中; tap 左上; back
home; tap 準備と確認
tap '1　字幕を動画に重ねる'; sleep 4; shot 24_demo_app
adb shell am start -W -a android.settings.SETTINGS; sleep 3; shot 25_demo_light
adb logcat -d > shots/logcat.txt; ! grep -E "FATAL EXCEPTION|開始できませんでした" shots/logcat.txt
