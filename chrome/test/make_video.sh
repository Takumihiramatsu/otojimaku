#!/usr/bin/env bash
# 先に字幕化する方式のテスト動画。使い方: make_video.sh <音声.wav> <出力フォルダ>
set -euo pipefail
mkdir -p "$2"
V='-f lavfi -i testsrc2=s=640x360:r=24'
ffmpeg -loglevel error -y -i "$1" $V -shortest -map 1:v -map 0:a -ac 2 -c:v libvpx -b:v 500k -deadline realtime -cpu-used 8 -g 48 -c:a libopus -b:a 128k "$2/plain.webm" </dev/null
ls -l "$2"
