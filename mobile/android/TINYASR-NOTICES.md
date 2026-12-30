# TinyASR Android integration notices

Zurvan Android uses the TinyASR Rust speech-recognition engine:
- Upstream source: https://github.com/dkaraush/tinyasr
- Pinned source revision: c2e03f26442ab2e4b9e14c3919a85eede2f86d84
- Persian recognition pack: TelegramMessenger/TinyASR, models/fa.tzf.gz, pinned model revision 444b8ff
- VAD model: TelegramMessenger/TinyASR, models/silero_vad.onnx.gz, same model revision

The TinyASR engine source declares Apache-2.0 in its Cargo manifest. The model repository currently exposes differing license metadata across its model-card and file pages; verify the exact model-pack redistribution terms before distributing APKs outside this project. The model files are downloaded at build time and are not committed to this repository.

The native engine and model execute locally. Microphone audio is not uploaded by this integration.
