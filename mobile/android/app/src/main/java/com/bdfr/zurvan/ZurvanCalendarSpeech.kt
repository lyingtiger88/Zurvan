package com.bdfr.zurvan

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.bdfr.zurvan.tinyava.data.AvaPersianVoice
import com.bdfr.zurvan.tinyava.data.SettingsState
import com.bdfr.zurvan.tinyava.engine.LanguageSpanSplitter
import com.bdfr.zurvan.tinyava.engine.PersianTextNormalizer
import com.bdfr.zurvan.tinyava.engine.TinyAvaEngine
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Zurvan's offline neural speech engine.
 * No Android TextToSpeech engine or installed system voice is used.
 */
object ZurvanCalendarSpeech {
    private val generation = AtomicLong(0L)
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "zurvan-tiny-ava").apply { isDaemon = true }
    }

    @Volatile private var activeTrack: AudioTrack? = null

    fun speak(context: Context, text: String) {
        if (text.isBlank()) return
        val prefs = context.getSharedPreferences("zurvan_voice", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("tts_enabled", false)) return

        val requestId = generation.incrementAndGet()
        stopTrack()
        val app = context.applicationContext

        worker.execute {
            try {
                val engine = TinyAvaEngine.getInstance(app)
                engine.ensureLoaded()

                val voice = runCatching {
                    AvaPersianVoice.valueOf(prefs.getString("tiny_ava_voice", "PARISA") ?: "PARISA")
                }.getOrDefault(AvaPersianVoice.PARISA)
                val settings = SettingsState(
                    persianVoice = voice,
                    speed = prefs.getFloat("tiny_ava_speed", 1.0f).coerceIn(0.75f, 1.3f),
                    pitchSemitones = prefs.getFloat("tiny_ava_pitch", 0.0f).coerceIn(-6.0f, 6.0f),
                    pitchRange = 1.05f,
                    convertNumbers = true,
                    enableEnglishVoice = false,
                    convertEnglishUi = true,
                    enablePhraseCache = true
                )

                for (sentence in PersianTextNormalizer.splitSentences(text)) {
                    if (generation.get() != requestId) return@execute
                    val wave = engine.synthesizeSentence(
                        rawSentence = sentence,
                        settings = settings,
                        defaultLang = LanguageSpanSplitter.Lang.FA,
                        isCancelled = { generation.get() != requestId }
                    )
                    if (generation.get() != requestId) return@execute
                    if (wave.isNotEmpty()) playPcm(engine.floatToPcm16Bytes(wave), requestId)
                }
            } catch (_: Throwable) {
                // Model/runtime failures are surfaced by the settings screen's status check.
            } finally {
                if (generation.get() == requestId) stopTrack()
            }
        }
    }

    fun stop() {
        generation.incrementAndGet()
        stopTrack()
    }

    private fun playPcm(pcm: ByteArray, requestId: Long) {
        if (pcm.isEmpty() || generation.get() != requestId) return
        val minBuffer = AudioTrack.getMinBufferSize(
            TinyAvaEngine.SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(TinyAvaEngine.SAMPLE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBuffer * 2, 16384))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        activeTrack = track
        try {
            track.play()
            var offset = 0
            while (offset < pcm.size && generation.get() == requestId) {
                val written = track.write(pcm, offset, minOf(8192, pcm.size - offset))
                if (written <= 0) break
                offset += written
            }
            val targetFrames = pcm.size / 2
            while (generation.get() == requestId && track.playbackHeadPosition.toLong() < targetFrames) {
                Thread.sleep(12)
            }
        } finally {
            if (activeTrack === track) activeTrack = null
            runCatching { track.pause() }
            runCatching { track.flush() }
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }

    private fun stopTrack() {
        val track = activeTrack ?: return
        activeTrack = null
        runCatching { track.pause() }
        runCatching { track.flush() }
        runCatching { track.stop() }
        runCatching { track.release() }
    }
}
