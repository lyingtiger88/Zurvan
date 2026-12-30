package com.bdfr.zurvan

/**
 * Persian conversational phrasing adapter for the offline voice assistant.
 *
 * TinyASR supplies the transcript; this layer maps common conversational
 * variants to the canonical command grammar consumed by VoiceCommandParser.
 * It deliberately does not execute actions or bypass confirmation/privacy rules.
 */
internal object VoiceNaturalLanguageNormalizer {
    private val faDigits = "۰۱۲۳۴۵۶۷۸۹"
    private val arDigits = "٠١٢٣٤٥٦٧٨٩"

    fun normalize(input: String): String {
        var text = buildString {
            input.forEach { ch ->
                val fa = faDigits.indexOf(ch)
                val ar = arDigits.indexOf(ch)
                append(when {
                    fa >= 0 -> '0' + fa
                    ar >= 0 -> '0' + ar
                    else -> ch
                })
            }
        }
            .replace("ي", "ی")
            .replace("ك", "ک")
            .replace("‌", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (text.isBlank()) return text

        // Normalize colloquial verbs and harmless ASR punctuation variation.
        text = text
            .replace(Regex("(?i)\\bرو\\b"), " را ")
            .replace(Regex("\\s+"), " ")
            .trim(' ', '،', ',', '.', '؟', '?')

        val hasToday = text.contains("امروز")
        val hasTomorrow = text.contains("فردا")
        val hasDate = hasToday || hasTomorrow || Regex(
            "(?:[0-9]{1,2}|یک|دو|سه|چهار|پنج|شش|هفت|هشت|نه|ده|یازده|دوازده|سی|بیست و یک|بیست و دو|بیست و سه|بیست و چهار|بیست و پنج|بیست و شش|بیست و هفت|بیست و هشت|بیست و نه|سی و یک)\\s+" +
                "(?:فروردین|اردیبهشت|خرداد|تیر|مرداد|شهریور|مهر|آبان|آذر|دی|بهمن|اسفند)"
        ).containsMatchIn(text)

        // Questions about what is happening today are occasion discovery requests.
        val asksWhatHappens = listOf(
            "چه خبره", "چه خبر", "چه مناسبت", "مناسبتی داریم", "چه اتفاقی",
            "مناسبت داریم", "امروز چی داریم", "امروز چه داریم"
        ).any(text::contains)
        if (asksWhatHappens && (hasToday || text.contains("امروز"))) {
            return "مناسبت های امروز را پیدا کن"
        }
        if (asksWhatHappens && hasTomorrow) {
            return "مناسبت های فردا را پیدا کن"
        }

        // Natural variants of occasion lookup/read.
        if (text.contains("مناسبت") && hasDate) {
            val read = listOf("بخون", "بخوان", "برام بخوان", "صوتی", "با صدا", "بلند").any(text::contains)
            val lookup = listOf("چه", "چی", "پیدا", "ببین", "نشون", "نشان", "لیست", "نمایش", "داریم").any(text::contains)
            if (read) return "$text مناسبت را بخوان"
            if (lookup && !text.contains("پیدا")) return "$text مناسبت را پیدا کن"
        }

        // "تاریخ ... را باز کن/ببر" and "می‌خواهم بروم به ..." mean calendar navigation.
        val navigationToDate = listOf(
            "باز کن", "ببر به", "برو به", "بریم به", "برو روی", "نمایش بده"
        ).any(text::contains)
        if (navigationToDate && (hasDate || text.contains("روز"))) {
            return "برو به روز " + text
        }

        // Turn conversational section requests into the existing navigation grammar.
        val sectionRequest = listOf("باز کن", "برو", "بریم", "وارد", "نشون بده", "نشان بده", "صفحه").any(text::contains)
        if (sectionRequest) {
            val section = when {
                text.contains("تنظیمات") && (text.contains("صدا") || text.contains("گفتار") || text.contains("دسترس")) -> "تنظیمات صدا"
                text.contains("تنظیمات") && text.contains("ظاهر") -> "تنظیمات ظاهر"
                text.contains("تنظیمات") && text.contains("زبان") -> "تنظیمات زبان"
                text.contains("تنظیمات") -> "تنظیمات"
                text.contains("یادآور") -> "یادآورها"
                text.contains("مناسبت") -> "مناسبت‌ها"
                text.contains("برنامه") -> "برنامه‌ها"
                text.contains("دسک") -> "زروان دسک"
                text.contains("تقویم") -> "تقویم"
                else -> null
            }
            if (section != null) return "برو $section"
        }

        // Add common colloquial creation cues without altering the user's title.
        text = text
            .replace(Regex("^(یه|یک)\\s+(جلسه|قرار)"), "ثبت واقعه $2")
            .replace(Regex("^(یه|یک)\\s+یادداشت"), "ثبت یادداشت")
            .replace(Regex("^(یه|یک)\\s+مناسبت"), "ثبت مناسبت")
            .replace(Regex("^(برای من|برام)\\s+"), "ثبت ")
            .replace(Regex("\\s+(ثبتش کن|ذخیره اش کن|ذخیره‌اش کن)$"), " ثبت کن")

        return text.replace(Regex("\\s+"), " ").trim()
    }
}
