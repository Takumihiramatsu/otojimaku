#!/usr/bin/env bash
# 効果音の種類を判定するモデル（CED-small）を取得する。Chrome版とAndroid版で共通（大きいのでリポジトリには置かない）。
set -euo pipefail
C=.model-cache
M=sherpa-onnx-ced-small-audio-tagging-2024-04-19
OUT=app/src/sumaho/assets/tag
mkdir -p "$C" "$OUT"
[ -f "$C/ced.tar.bz2" ] || curl -sSfL --retry 3 "https://github.com/k2-fsa/sherpa-onnx/releases/download/audio-tagging-models/$M.tar.bz2" -o "$C/ced.tar.bz2"
echo "a3c9ef3e7f8dcf2720b148bb3c32a882a896a4abb00450a6c091772c54d11ef5  $C/ced.tar.bz2" | sha256sum -c -
tar xjf "$C/ced.tar.bz2" -C "$C" "$M/model.int8.onnx" "$M/class_labels_indices.csv"
cp "$C/$M/model.int8.onnx" "$OUT/ced.onnx"
cp "$C/$M/class_labels_indices.csv" "$OUT/labels.csv"
ls -l "$OUT"
