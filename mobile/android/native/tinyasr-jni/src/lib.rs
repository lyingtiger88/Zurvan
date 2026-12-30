use jni::objects::{JByteArray, JClass, JFloatArray, JString};
use jni::sys::{jboolean, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use std::sync::{Mutex, OnceLock};
use tinyasr::{Files, Models, Transcription};

static MODELS: OnceLock<Mutex<Option<Models>>> = OnceLock::new();
fn models() -> &'static Mutex<Option<Models>> { MODELS.get_or_init(|| Mutex::new(None)) }

#[no_mangle]
pub extern "system" fn Java_com_bdfr_zurvan_TinyAsrNative_nativeLoad(
    mut env: JNIEnv, _class: JClass, asr: JByteArray, vad: JByteArray
) -> jboolean {
    let result = (|| -> Result<(), String> {
        let asr_bytes = env.convert_byte_array(asr).map_err(|e| e.to_string())?;
        let vad_bytes = env.convert_byte_array(vad).map_err(|e| e.to_string())?;
        let mut loaded = Models::load(Files { asr: &asr_bytes, vad: &vad_bytes }).map_err(|e| e.to_string())?;
        loaded.set_threads(2);
        *models().lock().map_err(|e| e.to_string())? = Some(loaded);
        Ok(())
    })();
    if result.is_ok() { JNI_TRUE } else { JNI_FALSE }
}

#[no_mangle]
pub extern "system" fn Java_com_bdfr_zurvan_TinyAsrNative_nativeTranscribe(
    mut env: JNIEnv, _class: JClass, audio: JFloatArray
) -> jstring {
    let result = (|| -> Result<String, String> {
        // jni-rs 0.21.1 exposes primitive-array region access, not
        // convert_float_array. Copy the Java float[] into an owned Rust buffer.
        let sample_count = env.get_array_length(&audio).map_err(|e| e.to_string())?;
        if sample_count < 4_000 {
            return Err("صدای ضبط‌شده خیلی کوتاه است.".to_string());
        }
        let mut pcm = vec![0.0_f32; sample_count as usize];
        env.get_float_array_region(&audio, 0, &mut pcm)
            .map_err(|e| e.to_string())?;
        let guard = models().lock().map_err(|e| e.to_string())?;
        let model = guard.as_ref().ok_or_else(|| "مدل TinyASR بارگذاری نشده است.".to_string())?;
        let mut transcription = Transcription::new(model, "fa", 4)?;
        transcription.push(&pcm);
        transcription.finish();
        let mut output = String::new();
        for words in transcription {
            for word in words {
                if !output.is_empty() && !word.join { output.push(' '); }
                output.push_str(&word.text);
            }
        }
        let output = output.trim().to_string();
        if output.is_empty() { Err("گفتاری تشخیص داده نشد.".to_string()) } else { Ok(output) }
    })();
    let value = result.unwrap_or_else(|e| format!("__TINYASR_ERROR__:{e}"));
    env.new_string(value).map(JString::into_raw).unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_bdfr_zurvan_TinyAsrNative_nativeClose(_env: JNIEnv, _class: JClass) {
    if let Some(slot) = MODELS.get() {
        if let Ok(mut guard) = slot.lock() { *guard = None; }
    }
}
