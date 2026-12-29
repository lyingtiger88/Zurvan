package com.bdfr.zurvan

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * App-wide calendar reader. It follows the existing accessibility TTS toggle
 * and speaks locally through the device's Persian TTS voice.
 */
object ZurvanCalendarSpeech {
    @Volatile private var engine: TextToSpeech? = null
    @Volatile private var ready = false
    @Volatile private var pendingText: String? = null

    fun speak(context: Context, text: String) {
        if (text.isBlank()) return
        val prefs = context.getSharedPreferences("zurvan_voice", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("tts_enabled", false)) return
        synchronized(this) {
            if (engine == null) {
                engine = TextToSpeech(context.applicationContext) { status ->
                    synchronized(this) {
                        val current = engine ?: return@synchronized
                        ready = status == TextToSpeech.SUCCESS &&
                            current.setLanguage(Locale.forLanguageTag("fa-IR")) >= TextToSpeech.LANG_AVAILABLE
                        val queued = pendingText
                        pendingText = null
                        if (ready && !queued.isNullOrBlank()) {
                            current.speak(queued, TextToSpeech.QUEUE_FLUSH, null, "zurvan_calendar_day")
                        }
                    }
                }
            }
            if (ready) engine?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "zurvan_calendar_day")
            else pendingText = text
        }
    }

    fun stop() {
        synchronized(this) {
            pendingText = null
            engine?.stop()
        }
    }
}
