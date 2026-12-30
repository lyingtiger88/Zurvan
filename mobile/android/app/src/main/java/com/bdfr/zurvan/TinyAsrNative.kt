package com.bdfr.zurvan

internal object TinyAsrNative {
    init { System.loadLibrary("tinyasr_jni") }
    external fun nativeLoad(asr: ByteArray, vad: ByteArray): Boolean
    external fun nativeTranscribe(audio: FloatArray): String
    external fun nativeClose()
}
