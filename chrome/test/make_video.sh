#!/usr/bin/env bash
# 先に字幕化する方式のテスト動画。使い方: make_video.sh <音声.wav> <出力フォルダ>
set -euo pipefail
mkdir -p "$2"
V='-f lavfi -i testsrc2=s=640x360:r=24'
ffmpeg -loglevel error -y -i "$1" $V -shortest -map 1:v -map 0:a -ac 2 -c:v libvpx -b:v 500k -deadline realtime -cpu-used 8 -g 48 -c:a libopus -b:a 128k "$2/plain.webm" </dev/null
# 同じ作品を、24.2秒の所で前後を入れ替えたもの（予約の試験の2件目）
ffmpeg -loglevel error -y -i "$2/plain.webm" -filter_complex '[0:v]split[v1][v2];[0:a]asplit[a1][a2];[v1]trim=24.2,setpts=PTS-STARTPTS[a];[a1]atrim=24.2,asetpts=PTS-STARTPTS[b];[v2]trim=0:24.2,setpts=PTS-STARTPTS[c];[a2]atrim=0:24.2,asetpts=PTS-STARTPTS[d];[a][b][c][d]concat=n=2:v=1:a=1' \
  -c:v libvpx -b:v 500k -deadline realtime -cpu-used 8 -g 48 -c:a libopus -b:a 128k "$2/turned.webm" </dev/null
ls -l "$2"
