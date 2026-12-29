#!/usr/bin/env bash
# 拡張機能をそのまま読み込めるフォルダ（dist/otojimaku-chrome）にまとめる。先に tools/fetch_speech_model.sh と tools/fetch_sound_model.sh を実行しておく。
set -euo pipefail
cd "$(dirname "$0")/.."
OUT=dist/otojimaku-chrome
rm -rf "$OUT" && mkdir -p "$OUT/vendor" "$OUT/assets/speech"
(cd chrome && npm ci --silent --ignore-scripts)
cp chrome/{manifest.json,*.html,background.js,popup.js,band.js,mic.js,offscreen.js,content.js,capture-worklet.js,sound-worker.js,speech-worker.js,ui.css,icon128.png} "$OUT/"
cp -r chrome/lib "$OUT/"
cp chrome/node_modules/onnxruntime-web/dist/{ort.wasm.min.mjs,ort-wasm-simd-threaded.mjs,ort-wasm-simd-threaded.wasm} "$OUT/vendor/"
cp chrome/assets/yamnet.onnx app/src/main/assets/{sounds.tsv,ced_labels.txt,yamnet_labels.txt} app/src/sumaho/assets/tag/ced.onnx "$OUT/assets/"
cp app/src/sumaho/assets/speech/* "$OUT/assets/speech/"
cp NOTICE.md "$OUT/"
du -sh "$OUT"
