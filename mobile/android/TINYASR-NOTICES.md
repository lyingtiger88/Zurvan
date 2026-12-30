# TinyASR Android integration notices

Zurvan Android uses the TinyASR Rust speech-recognition engine and its official Persian model pack:
- Engine source: https://github.com/dkaraush/tinyasr
- Pinned engine revision: c2e03f26442ab2e4b9e14c3919a85eede2f86d84
- Persian model: https://huggingface.co/TelegramMessenger/TinyASR, `models/fa.tzf.gz`
- Pinned model repository revision: 444b8ff
- VAD model: `models/silero_vad.onnx.gz` from the same model repository revision

The upstream model card identifies the engine and shipped quantized models as Apache License 2.0. The complete Apache 2.0 license text is included at `app/src/main/assets/third_party/TINYASR-APACHE-2.0.txt`. The upstream model card attributes the voice activity detector to Silero VAD (MIT).

The model pack is downloaded during Android build preparation and is not committed to this repository. Recognition runs locally on the device; recorded microphone audio is not uploaded by this integration.
