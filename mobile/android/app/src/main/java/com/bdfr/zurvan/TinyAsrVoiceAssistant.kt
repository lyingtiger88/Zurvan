package com.bdfr.zurvan

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.icu.util.Calendar
import android.icu.util.ULocale
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.zip.GZIPInputStream

private object TinyAsrEngine {
    @Volatile private var loaded = false

    private fun readGzipAsset(context: Context, name: String): ByteArray =
        context.assets.open(name).use { GZIPInputStream(it).use { gzip -> gzip.readBytes() } }

    fun close() { loaded = false; runCatching { TinyAsrNative.nativeClose() } }

    suspend fun transcribe(context: Context, pcm: FloatArray): String = withContext(Dispatchers.IO) {
        if (!loaded) {
            val asr = readGzipAsset(context, "models/tinyasr-fa.tzf.gz")
            val vad = readGzipAsset(context, "models/tinyasr-silero-vad.onnx.gz")
            check(TinyAsrNative.nativeLoad(asr, vad)) { "بارگذاری مدل TinyASR ناموفق بود." }
            loaded = true
        }
        val text = TinyAsrNative.nativeTranscribe(pcm)
        if (text.startsWith("__TINYASR_ERROR__:")) error(text.removePrefix("__TINYASR_ERROR__:"))
        text
    }
}

private class TinyAsrRecorder {
    @Volatile private var active = false
    @Volatile private var recorder: AudioRecord? = null

    fun stop() {
        active = false
        runCatching { recorder?.stop() }
    }

    fun record(): FloatArray {
        val rate = 16_000
        val minimum = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(minimum > 0) { "ضبط صدا در این دستگاه در دسترس نیست." }
        val audio = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum * 2, 8192))
        check(audio.state == AudioRecord.STATE_INITIALIZED) {
            audio.release()
            "دسترسی به میکروفون برقرار نشد."
        }
        recorder = audio
        active = true
        val buffer = ShortArray(2048)
        val output = ArrayList<Float>(rate * 12)
        try {
            audio.startRecording()
            val start = System.currentTimeMillis()
            while (active && System.currentTimeMillis() - start < 30_000L) {
                val count = audio.read(buffer, 0, buffer.size)
                if (count > 0) for (i in 0 until count) output.add(buffer[i] / 32768f)
            }
        } finally {
            active = false
            recorder = null
            runCatching { audio.stop() }
            audio.release()
        }
        output.toFloatArray()
    }
}

private enum class VoiceKind(val title: String) {
    EVENT("واقعه"), OCCASION("مناسبت"), NOTE("یادداشت")
}

private data class VoiceCommand(
    val kind: VoiceKind,
    val title: String,
    val dateKey: String,
    val hour: Int = 0,
    val minute: Int = 0,
    val month: Int = 1,
    val day: Int = 1
)

private object VoiceCommandParser {
    private val monthNames = listOf("فروردین","اردیبهشت","خرداد","تیر","مرداد","شهریور","مهر","آبان","آذر","دی","بهمن","اسفند")

    private fun digits(s: String): String {
        val fa = "۰۱۲۳۴۵۶۷۸۹"
        val ar = "٠١٢٣٤٥٦٧٨٩"
        return buildString {
            s.forEach { ch ->
                val f = fa.indexOf(ch)
                val a = ar.indexOf(ch)
                append(if (f >= 0) '0' + f else if (a >= 0) '0' + a else ch)
            }
        }
    }

    fun parse(raw: String): VoiceCommand {
        val text = digits(raw).replace("ي","ی").replace("ك","ک").trim()\n            .replace(Regex("""^(لطفا\\s+)?(ثبت|اضافه\\s+کن|اضافه\\s+کردن)\\s+"""), "")\n            .replace(Regex("""^(یک|یه)\\s+"""), "")
        val kind = when {
            text.startsWith("واقعه") || text.startsWith("رویداد") -> VoiceKind.EVENT
            text.startsWith("مناسبت") -> VoiceKind.OCCASION
            text.startsWith("یادداشت") || text.startsWith("نوت") -> VoiceKind.NOTE
            else -> error("جمله را با «واقعه»، «مناسبت» یا «یادداشت» شروع کنید.")
        }

        val calendar = Calendar.getInstance(ULocale("fa_IR@calendar=persian"))
        when {
            text.contains("پس فردا") -> calendar.add(Calendar.DAY_OF_MONTH, 2)
            text.contains("فردا") -> calendar.add(Calendar.DAY_OF_MONTH, 1)
        }
        val numericDate = Regex("""(13\d{2}|14\d{2}|15\d{2})\s*[/.-]\s*(\d{1,2})\s*[/.-]\s*(\d{1,2})""").find(text)
        val namedDate = Regex("""(\d{1,2})\s+(فروردین|اردیبهشت|خرداد|تیر|مرداد|شهریور|مهر|آبان|آذر|دی|بهمن|اسفند)""").find(text)
        val year = numericDate?.groupValues?.get(1)?.toInt() ?: calendar.get(Calendar.YEAR)
        val month = numericDate?.groupValues?.get(2)?.toInt()
            ?: namedDate?.groupValues?.get(2)?.let { monthNames.indexOf(it) + 1 }
            ?: calendar.get(Calendar.MONTH) + 1
        val day = numericDate?.groupValues?.get(3)?.toInt()
            ?: namedDate?.groupValues?.get(1)?.toInt()
            ?: calendar.get(Calendar.DAY_OF_MONTH)
        require(month in 1..12 && day in 1..31) { "تاریخ شمسی معتبر نیست." }

        val time = Regex("""ساعت\s*(\d{1,2})(?:\s*[:٫.]\s*(\d{1,2}))?\s*(صبح|بعدازظهر|عصر|شب)?""").find(text)
        var hour = time?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val minute = time?.groupValues?.get(2)?.takeIf { it.isNotBlank() }?.toIntOrNull() ?: 0
        val period = time?.groupValues?.get(3).orEmpty()
        if (period in listOf("بعدازظهر","عصر","شب") && hour < 12) hour += 12
        if (period == "صبح" && hour == 12) hour = 0

        val title = text
            .replace(Regex("""^(واقعه|رویداد|مناسبت|یادداشت|نوت)\s*[:：،-]?\s*"""), "")
            .replace(Regex("""(امروز|فردا|پس فردا|\d{1,2}\s+(?:فروردین|اردیبهشت|خرداد|تیر|مرداد|شهریور|مهر|آبان|آذر|دی|بهمن|اسفند)|13\d{2}\s*[/.-]\s*\d{1,2}\s*[/.-]\s*\d{1,2})"""), "")
            .replace(Regex("""ساعت\s*\d{1,2}(?:\s*[:٫.]\s*\d{1,2})?\s*(?:صبح|بعدازظهر|عصر|شب)?"""), "")
            .trim(' ', '،', ',', '.', '؛', ':', '-')
        require(title.length >= 2) { "عنوان یا متن فرمان مشخص نیست." }
        if (kind == VoiceKind.EVENT) require(time != null && hour in 0..23 && minute in 0..59) {
            "برای واقعه ساعت را اعلام کنید؛ مثلاً «واقعه جلسه فردا ساعت ۱۰ صبح»."
        }
        if (kind == VoiceKind.OCCASION) require(namedDate != null || numericDate != null) {
            "برای مناسبت، روز و ماه را هم اعلام کنید."
        }
        val key = "%04d-%02d-%02d".format(Locale.US, year, month, day)
        return VoiceCommand(kind, title, key, hour, minute, month, day)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ZurvanVoiceCommandAssistant(viewModel: ZurvanViewModel, licensed: Boolean, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val recorder = remember { TinyAsrRecorder() }
    var recording by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var transcript by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("فرمان را با نوع آن شروع کنید: واقعه، مناسبت یا یادداشت.") }
    var command by remember { mutableStateOf<VoiceCommand?>(null) }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            recording = true
            busy = true
            scope.launch {
                try {
                    val audio = withContext(Dispatchers.IO) { recorder.record() }
                    recording = false
                    check(audio.isNotEmpty()) { "صدایی ضبط نشد." }
                    status = "در حال تشخیص گفتار فارسی با TinyASR..."
                    transcript = TinyAsrEngine.transcribe(context, audio)
                    command = VoiceCommandParser.parse(transcript)
                    status = "فرمان تشخیص داده شد؛ اطلاعات را بررسی کنید."
                } catch (e: Exception) {
                    status = e.message ?: "تشخیص فرمان ناموفق بود."
                } finally {
                    recording = false
                    busy = false
                }
            }
        } else status = "برای استفاده از دستیار صوتی، مجوز میکروفون لازم است."
    }

    DisposableEffect(Unit) {
        onDispose { recorder.stop(); TinyAsrEngine.close() }
    }

    ModalBottomSheet(onDismissRequest = { recorder.stop(); onDismiss() }) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 28.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("دستیار صوتی زروان", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("نمونه: «واقعه جلسه فردا ساعت ۱۰ صبح»، «مناسبت سالگرد ۱۲ مهر»، «یادداشت خرید کتاب».")
            if (transcript.isNotBlank()) {
                Text("متن تشخیص‌داده‌شده", style = MaterialTheme.typography.labelLarge)
                Text(transcript)
            }
            command?.let {
                ElevatedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("پیش‌نمایش ثبت", fontWeight = FontWeight.Bold)
                        Text("نوع: " + it.kind.title)
                        Text("عنوان / متن: " + it.title)
                        Text("تاریخ شمسی: " + it.dateKey)
                        if (it.kind == VoiceKind.EVENT) Text("زمان: %02d:%02d".format(it.hour, it.minute))
                        if (it.kind == VoiceKind.OCCASION) Text("مناسبت سالانه · روز " + it.day + " ماه " + it.month)
                    }
                }
            }
            Text(status, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    modifier = Modifier.weight(1f),
                    enabled = licensed && !busy && !recording,
                    onClick = {
                        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                            permission.launch(Manifest.permission.RECORD_AUDIO)
                        } else permission.launch(Manifest.permission.RECORD_AUDIO)
                    }
                ) {
                    Icon(Icons.Outlined.Mic, null)
                    Spacer(Modifier.width(6.dp))
                    Text("شروع ضبط")
                }
                OutlinedButton(onClick = { recorder.stop(); recording = false }, enabled = recording) {
                    Icon(Icons.Outlined.Stop, null)
                    Text("توقف")
                }
            }
            Button(
                modifier = Modifier.fillMaxWidth(),
                enabled = licensed && command != null && !busy,
                onClick = {
                    val item = command ?: return@Button
                    runCatching {
                        when (item.kind) {
                            VoiceKind.EVENT -> viewModel.addPlan(item.title, item.dateKey, item.hour, item.minute, "event", false)
                            VoiceKind.OCCASION -> viewModel.addOccasion(item.title, CalendarPriority.PERSIAN, item.month, item.day, 0, 0)
                            VoiceKind.NOTE -> {
                                val oldNote = viewModel.notes.value.firstOrNull { it.dateKey == item.dateKey }
                                val combined = listOfNotNull(oldNote?.text?.takeIf { it.isNotBlank() }, item.title).joinToString("\n")
                                viewModel.saveNote(item.dateKey, combined, oldNote?.isPrivate ?: false)
                            }
                        }
                    }.onSuccess {
                        status = item.kind.title + " ثبت شد."
                        command = null
                        transcript = ""
                    }.onFailure { status = it.message ?: "ثبت فرمان ناموفق بود." }
                }
            ) { Text("تأیید و ثبت در زروان") }
            TextButton(onClick = { command = null; transcript = ""; status = "فرمان تازه را بیان کنید." }) {
                Text("پاک‌کردن و فرمان تازه")
            }
        }
    }
}
