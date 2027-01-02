# 模擬スマホの試験で使う道具。film_test.sh と line_test.sh から読み込む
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
noted() { adb shell dumpsys notification --noredact | grep -q "$1"; }
log() { adb logcat -d -v epoch -s Otojimaku OtojimakuTest OtojimakuPlayer OtojimakuClock > "shots/$1.log"; }
other() { adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.APP_MESSAGING >/dev/null; } # 「設定」は、重ねた表示を隠すので使わない
begin() { # 準備を始めて、黒い画面が出るまで進める
  app; tap 先に字幕化して見る; [ -z "${SHARE:-}" ] || tap 画面を共有; sleep 3
  film --ez talk true --ez full true "$@" --ef speed 1.8 --ei at 0 --ez play true; sleep 8
}
guard() { adb shell settings put secure enabled_accessibility_services null; sleep 1; adb shell settings put secure enabled_accessibility_services $PKG/$PKG.PipGuard; adb shell settings put secure accessibility_enabled 1; sleep 2; } # アプリを強制終了すると、オフに戻る
rec() { adb shell screenrecord --time-limit "$2" "/sdcard/$1.mp4" & sleep 1.5; } # 画面を録画する
seen() { local n; wait; for n in "$@"; do adb pull "/sdcard/$n.mp4" "shots/$n.mp4" >/dev/null; done; }
wait_n() { local i; for i in $(seq 1 "$3"); do [ "$(said "$1")" -ge "$2" ] && return 0; sleep 1; done; shot not_said; return 1; }
tested() { adb logcat -d -v raw -s OtojimakuTest | grep -c "$1" || true; }
touches() { # 横向きの動画の画面を、上から下まで9か所触る。全部が動画アプリに届くか。$1 記録の名前
  local a b y; a=$(tested 触られた)
  for y in 10 20 30 40 50 60 70 80 90; do adb shell input tap 1200 $((1080 * y / 100)); sleep 0.5; done; sleep 1
  b=$(tested 触られた); adb logcat -d | grep '触られた\|ntrusted touch' | tail -20 | tee "shots/$1.txt" || true
  adb shell dumpsys window windows | grep -A30 "Window{.*$PKG}" | grep -E "Window #|Requested w=|alpha=|frame=" >> "shots/$1.txt" || true
  echo "触った9か所のうち、届いたのは $((b - a)) か所" | tee -a "shots/$1.txt"; [ $((b - a)) = 9 ]
}
card() { # 2件予約し、終わりの画面で止まる動画アプリで始める。$1 終わりの画面の作り
  fresh; guard; app; tap 予約して続けて作る; tap 2件; tap この順に作り始める; [ -z "$(at 許可なしで作り始める)" ] || tap 許可なしで作り始める; guard; sleep 1 # 画面の文字を調べる道具は、ユーザー補助を止めることがある
  film --ez talk true --ez full true --ez auto false --ei series 2 --es card "$1" "${@:2}" --ef speed 1.8 --ei at 0 --ez play true
}
watch() { film --ei at 0 --ez play true; sleep 62; film --ei at 25 --ez play true; sleep 12; log "$1"; python3 tools/check_sync.py "shots/$1.log" ${2:-} | tee "shots/$1.txt"; }

boot() {
  adb wait-for-device; for i in 1 2 3 4 5; do adb root && break; sleep 5; adb wait-for-device; done; sleep 3; adb wait-for-device; adb shell "setprop persist.sys.locale ja-JP; stop; sleep 2; start"; sleep 5; adb wait-for-device
  for i in $(seq 1 60); do [ "$(adb shell getprop init.svc.bootanim | tr -d '\r')" = stopped ] && break; sleep 2; done; sleep 15
}
allow() { # 許可は、済ませた状態から始める
  adb shell appops set $PKG SYSTEM_ALERT_WINDOW allow; adb shell pm grant $PKG android.permission.RECORD_AUDIO; adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS
  adb shell settings put secure immersive_mode_confirmations confirmed; adb shell appops set $PKG PROJECT_MEDIA allow; adb shell cmd notification allow_listener $PKG/$PKG.MediaAccess
}
