#!/usr/bin/env bash
# スマホ用アプリに入れる音声認識の部品を取得する（大きいのでリポジトリには置かない）。
set -euo pipefail
B=https://github.com/k2-fsa/sherpa-onnx/releases/download
C=.model-cache
A=app/src/sumaho/assets/speech
mkdir -p "$C" "$A" app/libs app/src/androidTestSumaho/assets
get() { # URL ファイル名 SHA-256
  [ -f "$C/$2" ] || curl -sSfL --retry 3 "$B/$1" -o "$C/$2"
  echo "$3  $C/$2" | sha256sum -c -
}
M=sherpa-onnx-zipformer-ja-reazonspeech-2024-08-01
get v2.0.4/sherpa-onnx-2.0.4.aar sherpa-onnx.aar 1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc
get asr-models/silero_vad.onnx vad.onnx 9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6
get speaker-recongition-models/3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx speaker.onnx 53cab20ba8f2eb2f6e2d89ecc18e88ef3222169b61b4419cbc13666744a4574b
if [ ! -d "$C/$M" ]; then
  get asr-models/$M.tar.bz2 asr.tar.bz2 e0981d0d5d7b446d41010831b59091ebf57d2aa7b79980f67ca37af460b5842d
  tar xjf "$C/asr.tar.bz2" -C "$C" --exclude='encoder-epoch-99-avg-1.onnx'
  rm "$C/asr.tar.bz2"
fi
cp "$C/sherpa-onnx.aar" app/libs/
cp "$C/vad.onnx" "$C/speaker.onnx" "$C/$M/tokens.txt" "$A/"
for p in encoder decoder joiner; do cp "$C/$M/$p-epoch-99-avg-1.int8.onnx" "$A/$p.onnx"; done
# テスト用：モデル付属の日本語音声3本を、無音を挟んでつなぐ
T=$C/$M/test_wavs
ffmpeg -loglevel error -y -i $T/3.wav -i $T/4.wav -i $T/5.wav -filter_complex \
  '[0]aresample=16000,apad=pad_dur=1.2[a];[1]aresample=16000,apad=pad_dur=1.2[b];[2]aresample=16000,apad=pad_dur=2[c];[a][b][c]concat=n=3:v=0:a=1' \
  -ac 1 -ar 16000 -f s16le app/src/androidTestSumaho/assets/speech.pcm </dev/null
# テスト用：2人が間を置かずに話す掛け合い（A「早くおじいさんに」B「打ち上げの成功率は高い一方」A「あの男の話を聞かせたかった」B「打ち上げ費用がおよそ百億円」）
ffmpeg -loglevel error -y -i $T/2.wav -i $T/4.wav -filter_complex \
  '[0]aresample=16000,asplit[p][q];[1]aresample=16000,asplit[r][s];[p]atrim=0.55:2.1,asetpts=N/SR/TB,apad=pad_dur=0.1[a];[r]atrim=1.1:3.75,asetpts=N/SR/TB,apad=pad_dur=0.1[b];
   [q]atrim=2.25:4.95,asetpts=N/SR/TB,apad=pad_dur=0.1[c];[s]atrim=4.5:6.95,asetpts=N/SR/TB,apad=pad_dur=1.5[d];[a][b][c][d]concat=n=4:v=0:a=1' \
  -ac 1 -ar 16000 -f s16le app/src/androidTestSumaho/assets/exchange.pcm </dev/null
ls -l "$A"
