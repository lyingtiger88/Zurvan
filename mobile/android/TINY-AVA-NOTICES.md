# Tiny-Ava notices

Zurvan Android vendors the Tiny-Ava v2 inference frontend, adapted from:
https://github.com/mallahyari/tiny-ava

The upstream Android inference code is licensed under Apache-2.0. The Tiny-Ava v2 ONNX model is licensed under Creative Commons Attribution 4.0 International (CC BY 4.0). Required attribution:

> Powered by tiny-ava (Mehdi Allahyari / OncillaAI)
> https://huggingface.co/mehdi-hf/tiny-ava

The Persian G2P frontend model is from `mehdi-hf/persian-g2p-tiny`, licensed MIT:
https://huggingface.co/mehdi-hf/persian-g2p-tiny

The TTS model is downloaded during Android builds and verified against the published SHA-256:
`ee49d4f51882cd7acbcd28ce7ace570e47897018d03db410b6b883bcc818bed2`

G2P ONNX files are fetched from the immutable upstream Tiny-Ava source revision pinned in
`mobile/android/app/build.gradle.kts`. All model files are bundled into the APK; runtime
speech synthesis does not require network access.
