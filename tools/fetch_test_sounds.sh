#!/usr/bin/env bash
# テスト用の実音（ESC-50、CC BY-NC）を取得する。リポジトリには保存しない。
set -euo pipefail
OUT=app/src/androidTest/assets
mkdir -p "$OUT"
while read -r name file; do
  curl -sSfL "https://raw.githubusercontent.com/karolpiczak/ESC-50/master/audio/$file" -o /tmp/s.wav
  ffmpeg -loglevel error -y -i /tmp/s.wav -ac 1 -ar 16000 -f s16le "$OUT/$name.pcm" </dev/null
done <<'L'
rain 1-17367-A-10.wav
dog 1-100032-A-0.wav
knock 1-101336-A-30.wav
glass 1-20133-A-39.wav
L
