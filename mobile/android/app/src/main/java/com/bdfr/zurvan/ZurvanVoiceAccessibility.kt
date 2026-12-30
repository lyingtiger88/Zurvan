package com.bdfr.zurvan

import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.bdfr.zurvan.tinyava.data.AvaPersianVoice

/** Persian speech accessibility powered exclusively by the offline Tiny-Ava neural model. */
@Composable
fun ZurvanVoiceAccessibility() {
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("موتور عصبی Tiny-Ava پس از آماده‌سازی مدل آماده خواندن آفلاین است.") }
    var speaking by remember { mutableStateOf(false) }
    val voicePrefs = remember(context) {
        context.getSharedPreferences("zurvan_voice", android.content.Context.MODE_PRIVATE)
    }
    var ttsEnabled by remember { mutableStateOf(voicePrefs.getBoolean("tts_enabled", false)) }
    var selectedVoice by remember {
        mutableStateOf(
            runCatching {
                AvaPersianVoice.valueOf(voicePrefs.getString("tiny_ava_voice", "PARISA") ?: "PARISA")
            }.getOrDefault(AvaPersianVoice.PARISA)
        )
    }

    val speechInput = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (result.resultCode == android.app.Activity.RESULT_OK && !spoken.isNullOrBlank()) {
            text = spoken
            status = "گفتار به متن تبدیل شد؛ پیش از ذخیره یا استفاده متن را بررسی کنید."
        } else {
            status = "متنی دریافت نشد یا تشخیص گفتار لغو شد."
        }
    }

    DisposableEffect(Unit) {
        onDispose { ZurvanCalendarSpeech.stop() }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("گفتار عصبی فارسی Tiny-Ava", style = MaterialTheme.typography.titleMedium)
        Text(
            "تولید صدا با مدل ONNX روی خود گوشی انجام می‌شود. پس از نصب برنامه، خواندن متن به اینترنت یا صدای فارسی نصب‌شده در Android وابسته نیست.",
            style = MaterialTheme.typography.bodySmall
        )

        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Switch(
                checked = ttsEnabled,
                onCheckedChange = { enabled ->
                    ttsEnabled = enabled
                    voicePrefs.edit().putBoolean("tts_enabled", enabled).apply()
                    if (!enabled) {
                        ZurvanCalendarSpeech.stop()
                        speaking = false
                        status = "خواندن عصبی غیرفعال شد."
                    } else {
                        status = "خواندن عصبی Tiny-Ava فعال شد."
                    }
                }
            )
            Text("فعال‌سازی گفتار عصبی فارسی", modifier = Modifier.padding(start = 8.dp))
        }

        Text("انتخاب صدای فارسی", style = MaterialTheme.typography.labelLarge)
        AvaPersianVoice.entries.forEach { voice ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
            ) {
                RadioButton(
                    selected = selectedVoice == voice,
                    onClick = {
                        selectedVoice = voice
                        voicePrefs.edit().putString("tiny_ava_voice", voice.name).apply()
                        ZurvanCalendarSpeech.stop()
                    }
                )
                Column {
                    Text(voice.labelFa)
                    Text(voice.subtitleFa, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text("متن برای خواندن یا ویرایش") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 3
        )

        Button(
            enabled = ttsEnabled,
            onClick = {
                val testText = "سلام. به زروان خوش آمدید. این صدای عصبی فارسی تاینی آوا است."
                speaking = true
                status = "در حال تولید صدا با مدل Tiny-Ava..."
                ZurvanCalendarSpeech.speak(context, testText)
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("آزمایش صدای Tiny-Ava") }

        Button(
            onClick = {
                val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fa-IR")
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "fa-IR")
                    putExtra(RecognizerIntent.EXTRA_PROMPT, "متن خود را به فارسی بگویید")
                }
                try {
                    speechInput.launch(request)
                } catch (_: Exception) {
                    status = "سرویس تشخیص گفتار روی این گوشی در دسترس نیست."
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("تبدیل صدا به متن") }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = ttsEnabled && text.isNotBlank(),
                onClick = {
                    speaking = true
                    status = "در حال تولید صدا با مدل Tiny-Ava..."
                    ZurvanCalendarSpeech.speak(context, text)
                }
            ) { Text("خواندن متن") }

            OutlinedButton(
                onClick = {
                    ZurvanCalendarSpeech.stop()
                    speaking = false
                    status = "پخش صدا متوقف شد."
                },
                enabled = speaking || ttsEnabled
            ) { Text("توقف صدا") }
        }
        if (status.isNotBlank()) {
            Text(status, style = MaterialTheme.typography.bodySmall)
        }
    }
}
