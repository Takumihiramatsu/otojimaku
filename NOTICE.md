# 使用している第三者の成果物

- `app/src/main/assets/yamnet.tflite` / `yamnet_labels.txt`：YAMNet（Google、Apache License 2.0）
  - 入手元: tensorflow/tflite-support、tensorflow/models
- `chrome/assets/yamnet.onnx`：上のYAMNetをONNX形式に変換したもの（出力が元のモデルと一致することを確認済み）
- ONNX Runtime Web（MIT License）
- TensorFlow Lite（Apache License 2.0）
- sherpa-onnx（Apache License 2.0）と ONNX Runtime（MIT License）
- 日本語音声認識モデル：ReazonSpeech の Zipformer モデルを sherpa-onnx が配布しているもの（sherpa-onnx-zipformer-ja-reazonspeech-2024-08-01）
- 発話の検出：Silero VAD、話者の区別：3D-Speaker（CAM++）
- テストだけに使用：ESC-50（CC BY-NC、リポジトリとアプリには含まない）

音声認識の部品はビルド時に `tools/fetch_speech_model.sh` が取得します。

作品の映像・音声・セリフ・字幕データは、このリポジトリに一切含みません。
