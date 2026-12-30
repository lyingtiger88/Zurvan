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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.zip.GZIPInputStream

private object TinyAsrEngine {
    @Volatile private var loaded = false
    private fun readGzipAsset(context: Context, name: String): ByteArray =
        context.assets.open(name).use { GZIPInputStream(it).use { gzip -> gzip.readBytes() } }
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
    fun stop() { active = false; runCatching { recorder?.stop() } }
    fun record(): FloatArray {
        val rate = 16_000
        val minimum = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(minimum > 0) { "ضبط صدا در این دستگاه در دسترس نیست." }
        val audio = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum * 2, 8192))
        check(audio.state == AudioRecord.STATE_INITIALIZED) { audio.release(); "دسترسی به میکروفون برقرار نشد." }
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
        return output.toFloatArray()
    }
}

private enum class VoiceActionKind {
    CREATE_EVENT, CREATE_OCCASION, CREATE_NOTE, SHOW_OCCASIONS, READ_OCCASIONS,
    GO_TO_DATE, SHOW_NOTES, READ_NOTES, SHOW_REMINDERS, READ_REMINDERS,
    SHOW_PLANS, READ_PLANS, OPEN_SECTION
}
private data class VoiceAction(
    val kind: VoiceActionKind, val summary: String, val title: String = "",
    val dateKey: String = "", val hour: Int = 0, val minute: Int = 0,
    val month: Int = 1, val day: Int = 1, val section: String = ""
) {
    val needsConfirmation get() = kind in setOf(VoiceActionKind.CREATE_EVENT, VoiceActionKind.CREATE_OCCASION, VoiceActionKind.CREATE_NOTE)
}

private object VoiceCommandParser {
    private val monthNames = listOf("فروردین","اردیبهشت","خرداد","تیر","مرداد","شهریور","مهر","آبان","آذر","دی","بهمن","اسفند")
    private val dayWords = mapOf("یک" to 1, "دو" to 2, "سه" to 3, "چهار" to 4, "پنج" to 5, "شش" to 6, "هفت" to 7, "هشت" to 8, "نه" to 9, "ده" to 10, "یازده" to 11, "دوازده" to 12, "سیزده" to 13, "چهارده" to 14, "پانزده" to 15, "شانزده" to 16, "هفده" to 17, "هجده" to 18, "نوزده" to 19, "بیست" to 20, "بیست و یک" to 21, "بیست و دو" to 22, "بیست و سه" to 23, "بیست و چهار" to 24, "بیست و پنج" to 25, "بیست و شش" to 26, "بیست و هفت" to 27, "بیست و هشت" to 28, "بیست و نه" to 29, "سی" to 30, "سی و یک" to 31)
    private fun normalize(raw: String): String {
        val fa = "۰۱۲۳۴۵۶۷۸۹"; val ar = "٠١٢٣٤٥٦٧٨٩"
        return buildString {
            raw.forEach { ch ->
                val f = fa.indexOf(ch); val a = ar.indexOf(ch)
                append(if (f >= 0) '0' + f else if (a >= 0) '0' + a else ch)
            }
        }.replace("ي","ی").replace("ك","ک").replace("‌"," ").replace(Regex("\\s+")," ").trim()
    }
    private data class DateParts(val year: Int, val month: Int, val day: Int) {
        val key get() = "%04d-%02d-%02d".format(Locale.US, year, month, day)
    }
    private fun extractDate(text: String): DateParts {
        val now = Calendar.getInstance(ULocale("fa_IR@calendar=persian"))
        val numeric = Regex("""(13\d{2}|14\d{2}|15\d{2})\s*[/.-]\s*(\d{1,2})\s*[/.-]\s*(\d{1,2})""").find(text)
        val named = Regex("""(\d{1,2}|بیست و یک|بیست و دو|بیست و سه|بیست و چهار|بیست و پنج|بیست و شش|بیست و هفت|بیست و هشت|بیست و نه|یازده|دوازده|سی و یک|سیزده|چهارده|پانزده|شانزده|هفده|هجده|نوزده|بیست|سی|یک|دو|سه|چهار|پنج|شش|هفت|هشت|نه|ده)\s+(فروردین|اردیبهشت|خرداد|تیر|مرداد|شهریور|مهر|آبان|آذر|دی|بهمن|اسفند)(?:\s+(13\d{2}|14\d{2}|15\d{2}))?""").find(text)
        if (numeric != null) return DateParts(numeric.groupValues[1].toInt(), numeric.groupValues[2].toInt(), numeric.groupValues[3].toInt())
        if (named != null) return DateParts(named.groupValues[3].toIntOrNull() ?: now.get(Calendar.YEAR), monthNames.indexOf(named.groupValues[2]) + 1, named.groupValues[1].toIntOrNull() ?: dayWords[named.groupValues[1]] ?: error("روز اعلام‌شده معتبر نیست."))
        val result = now.clone() as Calendar
        when { text.contains("پس فردا") -> result.add(Calendar.DAY_OF_MONTH, 2); text.contains("فردا") -> result.add(Calendar.DAY_OF_MONTH, 1) }
        return DateParts(result.get(Calendar.YEAR), result.get(Calendar.MONTH) + 1, result.get(Calendar.DAY_OF_MONTH))
    }
    private fun dateIsExplicit(text: String) =
        Regex("""(امروز|فردا|پس فردا|(\d{1,2}|بیست و یک|بیست و دو|بیست و سه|بیست و چهار|بیست و پنج|بیست و شش|بیست و هفت|بیست و هشت|بیست و نه|یازده|دوازده|سی و یک|سیزده|چهارده|پانزده|شانزده|هفده|هجده|نوزده|بیست|سی|یک|دو|سه|چهار|پنج|شش|هفت|هشت|نه|ده)\s+(فروردین|اردیبهشت|خرداد|تیر|مرداد|شهریور|مهر|آبان|آذر|دی|بهمن|اسفند)|13\d{2}\s*[/.-])""").containsMatchIn(text)

    fun parse(raw: String): VoiceAction {
        val text = normalize(raw)
        val date = extractDate(text)
        val time = Regex("""ساعت\s*(\d{1,2})(?:\s*[:٫.]\s*(\d{1,2}))?\s*(صبح|بعدازظهر|عصر|شب)?""").find(text)
        var hour = time?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val minute = time?.groupValues?.get(2)?.takeIf { it.isNotBlank() }?.toIntOrNull() ?: 0
        val period = time?.groupValues?.get(3).orEmpty()
        if (period in listOf("بعدازظهر","عصر","شب") && hour < 12) hour += 12
        if (period == "صبح" && hour == 12) hour = 0
        require(time == null || (hour in 0..23 && minute in 0..59)) { "ساعت اعلام‌شده معتبر نیست." }
        val read = listOf("بخون","بخوان","برام بخون","بلند","بگو","اعلام کن","با صدا","صوتی").any(text::contains)
        val explicitDate = dateIsExplicit(text)
        val isOccasion = text.contains("مناسبت")
        val isNote = text.contains("یادداشت") || text.contains("نوشته")
        val isReminder = text.contains("یادآور") || text.contains("یادآوری")
        val isEvent = text.contains("واقعه") || text.contains("رویداد") || text.contains("جلسه")

        if (isOccasion && listOf("پیدا","در بیار","نمایش","نشان","لیست","بخون","بخوان").any(text::contains)) {
            require(explicitDate) { "برای جست‌وجوی مناسبت، تاریخ را هم بگویید." }
            return VoiceAction(if (read) VoiceActionKind.READ_OCCASIONS else VoiceActionKind.SHOW_OCCASIONS,
                "مناسبت‌های روز ${date.day} ${monthNames[date.month - 1]} ${date.year}", dateKey = date.key, month = date.month, day = date.day)
        }
        if (text.contains("برو") && listOf("تنظیمات","تقویم","برنامه","مناسبت","یادآور","دسک").any(text::contains)) {
            val section = when {
                text.contains("تنظیمات") && (text.contains("صدا") || text.contains("دسترس")) -> "settings_accessibility"
                text.contains("تنظیمات") && text.contains("ظاهر") -> "settings_appearance"
                text.contains("تنظیمات") && text.contains("زبان") -> "settings_language"
                text.contains("تنظیمات") -> "settings"; text.contains("مناسبت") -> "occasions"
                text.contains("یادآور") -> "reminders"; text.contains("برنامه") -> "plans"
                text.contains("دسک") -> "desk"; else -> "calendar"
            }
            return VoiceAction(VoiceActionKind.OPEN_SECTION, "رفتن به بخش " + mapOf(
                "settings" to "تنظیمات", "occasions" to "مناسبت‌ها", "reminders" to "یادآورها",
                "plans" to "برنامه‌ها", "desk" to "زروان دسک", "calendar" to "تقویم").getValue(section), section = section)
        }
        if (text.contains("برو") && (text.contains("روز") || explicitDate)) {
            require(explicitDate) { "تاریخ موردنظر مشخص نیست." }
            return VoiceAction(VoiceActionKind.GO_TO_DATE, "رفتن به روز ${date.day} ${monthNames[date.month - 1]} ${date.year}",
                dateKey = date.key, month = date.month, day = date.day)
        }
        if (isNote && listOf("نمایش","اعلان","بخون","بخوان","پیدا","چه","چی","نشون","نشان").any(text::contains))
            return VoiceAction(if (read || text.contains("اعلان")) VoiceActionKind.READ_NOTES else VoiceActionKind.SHOW_NOTES,
                "یادداشت‌های عمومی روز ${date.day} ${monthNames[date.month - 1]}", dateKey = date.key)
        if (isReminder && listOf("نمایش","اعلان","بخون","بخوان","پیدا","چه","چی","نشون","نشان").any(text::contains))
            return VoiceAction(if (read || text.contains("اعلان")) VoiceActionKind.READ_REMINDERS else VoiceActionKind.SHOW_REMINDERS,
                "یادآورهای عمومی روز ${date.day} ${monthNames[date.month - 1]}", dateKey = date.key)

        val isPlanQuery = (text.contains("برنامه") || text.contains("کارهای")) &&
            listOf("چی", "چه", "نمایش", "نشان", "لیست", "بخون", "بخوان", "دارم", "هست", "پیدا").any(text::contains)
        if (isPlanQuery) return VoiceAction(
            if (read) VoiceActionKind.READ_PLANS else VoiceActionKind.SHOW_PLANS,
            "برنامه‌های عمومی روز ${date.day} ${monthNames[date.month - 1]}", dateKey = date.key
        )

        val kind = when { isEvent -> VoiceActionKind.CREATE_EVENT; isOccasion -> VoiceActionKind.CREATE_OCCASION; isNote -> VoiceActionKind.CREATE_NOTE
            else -> error("نوع فرمان مشخص نیست. برای ثبت، بگویید واقعه، مناسبت یا یادداشت.") }
        if (kind == VoiceActionKind.CREATE_EVENT) require(time != null) { "برای ثبت واقعه، ساعت را هم اعلام کنید." }
        if (kind == VoiceActionKind.CREATE_OCCASION) require(explicitDate) { "برای ثبت مناسبت، روز و ماه را هم اعلام کنید." }
        val title = text
            .replace(Regex("""^(لطفا\s+)?(ثبت|اضافه\s+کن|اضافه\s+کردن)\s+"""), "")
            .replace(Regex("""^(یک|یه)\s+"""), "")
            .replace(Regex("""(واقعه|رویداد|مناسبت|یادداشت|نوشته|نوت)\s*[:：،-]?\s*"""), "")
            .replace(Regex("""(امروز|فردا|پس فردا|\d{1,2}\s+(?:فروردین|اردیبهشت|خرداد|تیر|مرداد|شهریور|مهر|آبان|آذر|دی|بهمن|اسفند)|13\d{2}\s*[/.-]\s*\d{1,2}\s*[/.-]\s*\d{1,2})"""), "")
            .replace(Regex("""ساعت\s*\d{1,2}(?:\s*[:٫.]\s*\d{1,2})?\s*(?:صبح|بعدازظهر|عصر|شب)?"""), "")
            .replace(Regex("""(لطفا|برام|برای من|ثبت کن|ذخیره کن|اضافه کن)$"""), "")
            .trim(' ', '،', ',', '.', '؛', ':', '-')
        require(title.length >= 2) { "عنوان یا متن فرمان مشخص نیست." }
        val type = when(kind) { VoiceActionKind.CREATE_EVENT -> "واقعه"; VoiceActionKind.CREATE_OCCASION -> "مناسبت"; else -> "یادداشت" }
        val summary = "ثبت $type «$title» برای ${date.day} ${monthNames[date.month - 1]} ${date.year}" +
            if (kind == VoiceActionKind.CREATE_EVENT) " ساعت %02d:%02d".format(hour, minute) else ""
        return VoiceAction(kind, summary, title, date.key, hour, minute, date.month, date.day)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ZurvanVoiceCommandAssistant(
    viewModel: ZurvanViewModel, licensed: Boolean, onNavigate: (String) -> Unit,
    onJumpToDate: (String) -> Unit, onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val recorder = remember { TinyAsrRecorder() }
    val plans by viewModel.plans.collectAsStateWithLifecycle()
    val occasions by viewModel.occasions.collectAsStateWithLifecycle()
    val reminders by viewModel.reminders.collectAsStateWithLifecycle()
    val notes by viewModel.notes.collectAsStateWithLifecycle()
    var recording by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var transcript by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("فرمان را بیان کنید؛ دستیار می‌تواند ثبت کند، جست‌وجو کند، بخواند یا بین بخش‌ها جابه‌جا شود.") }
    var action by remember { mutableStateOf<VoiceAction?>(null) }
    var result by remember { mutableStateOf("") }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) { status = "برای استفاده از دستیار صوتی، مجوز میکروفون لازم است."; return@rememberLauncherForActivityResult }
        recording = true; busy = true; status = "در حال ضبط فرمان..."
        scope.launch {
            try {
                val audio = withContext(Dispatchers.IO) { recorder.record() }
                recording = false
                check(audio.isNotEmpty()) { "صدایی ضبط نشد." }
                status = "در حال تشخیص گفتار فارسی با TinyASR..."
                transcript = TinyAsrEngine.transcribe(context, audio)
                action = VoiceCommandParser.parse(VoiceNaturalLanguageNormalizer.normalize(transcript))
                result = ""
                val parsed = action!!
                if (parsed.needsConfirmation) status = "خلاصه فرمان آماده است؛ برای ثبت تأیید کنید."
                else {
                    result = executeReadAction(context, parsed, plans, occasions, reminders, notes, onNavigate, onJumpToDate)
                    status = "فرمان اجرا شد."
                    if (parsed.kind in setOf(VoiceActionKind.READ_OCCASIONS, VoiceActionKind.READ_NOTES, VoiceActionKind.READ_REMINDERS, VoiceActionKind.READ_PLANS))
                        ZurvanCalendarSpeech.speak(context, result)
                }
            } catch (e: Exception) { action = null; status = e.message ?: "تشخیص فرمان ناموفق بود." }
            finally { recording = false; busy = false }
        }
    }
    DisposableEffect(Unit) { onDispose { recorder.stop() } }
    ModalBottomSheet(onDismissRequest = { recorder.stop(); onDismiss() }) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 28.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("دستیار صوتی زروان", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("نمونه: «یه جلسه برای فردا ساعت ۱۰ صبح ثبت کن»، «امروز چه خبره؟»، «مناسبت‌های ده دی رو پیدا کن»، «مناسبت‌های امروز رو بلند بخون»، «منو ببر روی ۲۰ آبان»، «یادداشت‌های امروز رو بخون»، «امروز چه برنامه‌ای دارم؟»، «تنظیمات صدا رو باز کن».")
            if (transcript.isNotBlank()) { Text("متن تشخیص‌داده‌شده", style = MaterialTheme.typography.labelLarge); Text(transcript) }
            action?.let { current ->
                ElevatedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(if (current.needsConfirmation) "خلاصه برای تأیید" else "نتیجه فرمان", fontWeight = FontWeight.Bold)
                        Text(current.summary)
                        if (result.isNotBlank()) Text(result)
                    }
                }
            }
            Text(status, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(modifier = Modifier.weight(1f), enabled = !busy && !recording,
                    onClick = { permission.launch(Manifest.permission.RECORD_AUDIO) }) {
                    Icon(Icons.Outlined.Mic, null); Spacer(Modifier.width(6.dp)); Text(if (recording) "در حال ضبط..." else "ضبط فرمان")
                }
                OutlinedButton(onClick = { recorder.stop(); recording = false }, enabled = recording) {
                    Icon(Icons.Outlined.Stop, null); Text("توقف")
                }
            }
            if (action?.needsConfirmation == true) {
                Button(modifier = Modifier.fillMaxWidth(), enabled = licensed && !busy, onClick = {
                    val item = action ?: return@Button
                    runCatching {
                        when (item.kind) {
                            VoiceActionKind.CREATE_EVENT -> viewModel.addPlan(item.title, item.dateKey, item.hour, item.minute, "event", false)
                            VoiceActionKind.CREATE_OCCASION -> viewModel.addOccasion(item.title, CalendarPriority.PERSIAN, item.month, item.day, 0, 0)
                            VoiceActionKind.CREATE_NOTE -> {
                                val old = notes.firstOrNull { it.dateKey == item.dateKey }
                                check(old?.isPrivate != true) { "یادداشت خصوصی موجود است؛ برای حفظ حریم خصوصی، فرمان صوتی آن را جایگزین نمی‌کند." }
                                viewModel.saveNote(item.dateKey, listOfNotNull(old?.text?.takeIf { it.isNotBlank() }, item.title).joinToString("\n"), false)
                            }
                            else -> error("این فرمان قابل ثبت نیست.")
                        }
                    }.onSuccess { status = "ثبت انجام شد."; result = item.summary; action = null }
                        .onFailure { status = it.message ?: "ثبت فرمان ناموفق بود." }
                }) { Text("تأیید و ثبت") }
            }
            TextButton(onClick = { action = null; transcript = ""; result = ""; status = "فرمان تازه را بیان کنید." }) { Text("فرمان تازه") }
        }
    }
}

private fun executeReadAction(
    context: Context, action: VoiceAction, plans: List<LocalPlan>, occasions: List<LocalOccasion>,
    reminders: List<LocalReminder>, notes: List<LocalDayNote>, onNavigate: (String) -> Unit,
    onJumpToDate: (String) -> Unit
): String {
    val months = listOf("فروردین","اردیبهشت","خرداد","تیر","مرداد","شهریور","مهر","آبان","آذر","دی","بهمن","اسفند")
    return when (action.kind) {
        VoiceActionKind.OPEN_SECTION -> { onNavigate(action.section); "بخش درخواستی باز شد." }
        VoiceActionKind.GO_TO_DATE -> {
            onNavigate("calendar"); onJumpToDate(action.dateKey)
            "تقویم روی تاریخ ${action.day} ${months[action.month - 1]} تنظیم شد."
        }
        VoiceActionKind.SHOW_OCCASIONS, VoiceActionKind.READ_OCCASIONS -> {
            val p = action.dateKey.split("-").map { it.toInt() }
            val day = AndroidCalendarEngine.buildPersianMonth(p[0], p[1]).days.first { it.persianDay == p[2] }
            val selected = ZurvanOccasionDisplay.current(context)
            val builtIn = ZurvanBuiltInOccasions.onDay(day, occasions, selected).map { it.title }
            val official = ZurvanOccasionDatabase.officialTimeline(context, p[0]).filter { it.month == p[1] && it.day == p[2] }.map { it.title }
            val all = (builtIn + official).distinct()
            if (all.isEmpty()) "برای ${p[2]} ${months[p[1] - 1]} ${p[0]} مناسبتی در فهرست محلی پیدا نشد."
            else "مناسبت‌های ${p[2]} ${months[p[1] - 1]}: " + all.joinToString("، ")
        }
        VoiceActionKind.SHOW_NOTES, VoiceActionKind.READ_NOTES -> {
            val public = notes.filter { it.dateKey == action.dateKey && !it.isPrivate && it.text.isNotBlank() }
            if (public.isEmpty()) "یادداشت عمومی برای این تاریخ پیدا نشد." else public.joinToString("؛ ") { it.text }
        }
        VoiceActionKind.SHOW_REMINDERS, VoiceActionKind.READ_REMINDERS -> {
            val public = reminders.filter { it.dateKey == action.dateKey && !it.isPrivate && !it.acknowledged }
            if (public.isEmpty()) "یادآور عمومی برای این تاریخ وجود ندارد." else "یادآورهای عمومی: " + public.joinToString("، ") { it.title }
        }
        VoiceActionKind.SHOW_PLANS, VoiceActionKind.READ_PLANS -> {
            val public = plans.filter { it.dateKey == action.dateKey && !it.isPrivate }
                .sortedWith(compareBy<LocalPlan> { it.hour }.thenBy { it.minute })
            if (public.isEmpty()) "برنامه عمومی برای این تاریخ پیدا نشد."
            else "برنامه‌های عمومی: " + public.joinToString("؛ ") {
                "%02d:%02d %s%s".format(it.hour, it.minute, if (it.completed) "انجام‌شده: " else "", it.title)
            }
        }
        else -> "فرمان پشتیبانی نمی‌شود."
    }
}
