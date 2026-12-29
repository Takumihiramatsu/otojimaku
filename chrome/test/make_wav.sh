#!/usr/bin/env bash
# テスト用の音：無音2秒 → 犬3秒 → 日本語音声 → 雨5秒 → 2人の間のない掛け合い。先に tools/ の取得スクリプト2つを実行しておく。
set -euo pipefail
raw='-f s16le -ar 16000 -ac 1'
A=app/src/androidTest/assets
ffmpeg -loglevel error -y -f lavfi -t 2 -i anullsrc=r=16000:cl=mono $raw -t 3 -i $A/dog.pcm \
  $raw -i app/src/androidTestSumaho/assets/speech.pcm $raw -i $A/rain.pcm $raw -i app/src/androidTestSumaho/assets/exchange.pcm \
  -filter_complex '[1]apad=pad_dur=1[k];[2]apad=pad_dur=1[s];[3]apad=pad_dur=1[r];[0][k][s][r][4]concat=n=5:v=0:a=1' \
  -ar 48000 -c:a pcm_s16le "$1" </dev/null
