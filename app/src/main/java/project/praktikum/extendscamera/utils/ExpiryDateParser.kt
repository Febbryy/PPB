package project.praktikum.extendscamera.utils

import java.util.Calendar
import java.util.Locale

data class ParsedExpiryDate(
    val timestampMs: Long,
    val matchedText: String,
    val isMonthYearOnly: Boolean
)

object ExpiryDateParser {

    private val MONTH_MAP = mapOf(
        "jan" to 1, "januari" to 1, "january" to 1,
        "feb" to 2, "februari" to 2, "february" to 2, "peb" to 2,
        "mar" to 3, "maret" to 3, "march" to 3,
        "apr" to 4, "april" to 4,
        "mei" to 5, "may" to 5,
        "jun" to 6, "juni" to 6, "june" to 6,
        "jul" to 7, "juli" to 7, "july" to 7,
        "agu" to 8, "agt" to 8, "agst" to 8, "agustus" to 8, "aug" to 8, "august" to 8,
        "sep" to 9, "sept" to 9, "september" to 9,
        "okt" to 10, "oktober" to 10, "oct" to 10, "october" to 10,
        "nov" to 11, "nop" to 11, "november" to 11,
        "des" to 12, "desember" to 12, "dec" to 12, "december" to 12
    )

    private val EXPIRY_KEYWORD_REGEX = Regex(
        """\b(expd?|expired|expiry|ed|bb|bbd|best\s*before|use\s*by|(baik|sebaiknya)\s*digunakan(\s*sebelum)?|guna\s*sebelum|kadaluarsa|kadaluwarsa)\b""",
        RegexOption.IGNORE_CASE
    )

    private val PROD_KEYWORD_REGEX = Regex(
        """\b(mfg|mfd|prod|produksi|tgl\.?\s*prod|pd|pkd|packed|batch|lot)\b""",
        RegexOption.IGNORE_CASE
    )

    // Urutan dari paling spesifik (tanggal lengkap) ke bulan-tahun saja
    private val YMD_REGEX = Regex("""\b(20\d{2})\s*[-/. ]\s*(\d{1,2})\s*[-/. ]\s*(\d{1,2})\b""")
    private val DMY_REGEX = Regex("""\b(\d{1,2})\s*[-/. ]\s*(\d{1,2})\s*[-/. ]\s*(20\d{2}|\d{2})\b""")
    private val D_MON_Y_REGEX = Regex("""\b(\d{1,2})[\s./-]*([a-zA-Z]{3,9})[\s./-]*(20\d{2}|\d{2})\b""")
    private val MON_D_Y_REGEX = Regex("""\b([a-zA-Z]{3,9})[\s./-]*(\d{1,2})[\s,./-]*(20\d{2}|\d{2})\b""")
    private val MON_Y_REGEX = Regex("""\b([a-zA-Z]{3,9})[\s./-]*(20\d{2}|\d{2})\b""")
    private val MY_REGEX = Regex("""\b(\d{1,2})(?:\s*[-/]\s*(20\d{2}|\d{2})|\s+(20\d{2}))\b""")

    private data class Candidate(
        val range: IntRange,
        val result: ParsedExpiryDate,
        val score: Int
    )

    fun extract(rawOcrText: String): ParsedExpiryDate? {
        if (rawOcrText.isBlank()) return null

        val lines = rawOcrText
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()

        val allCandidates = mutableListOf<Candidate>()

        lines.forEachIndexed { index, line ->
            val prevIsExpiry = index > 0 && EXPIRY_KEYWORD_REGEX.containsMatchIn(lines[index - 1])
            val prevIsProdOnly = index > 0 &&
                    PROD_KEYWORD_REGEX.containsMatchIn(lines[index - 1]) &&
                    !EXPIRY_KEYWORD_REGEX.containsMatchIn(lines[index - 1])

            val expiryPositions = EXPIRY_KEYWORD_REGEX.findAll(line).map { it.range.first }.toList()
            val prodPositions = PROD_KEYWORD_REGEX.findAll(line).map { it.range.first }.toList()

            val lineCandidates = parseLineCandidates(line)
            for (cand in lineCandidates) {
                val pos = cand.range.first
                val lastExpiryBefore = expiryPositions.filter { it <= pos }.maxOrNull()
                val lastProdBefore = prodPositions.filter { it <= pos }.maxOrNull()

                var score = if (cand.result.isMonthYearOnly) 1 else 3
                when {
                    lastExpiryBefore != null && (lastProdBefore == null || lastExpiryBefore > lastProdBefore) -> score += 15
                    lastProdBefore != null -> score -= 12
                    prevIsExpiry -> score += 10
                    prevIsProdOnly -> score -= 8
                }
                allCandidates.add(cand.copy(score = score))
            }
        }

        // Ambil skor tertinggi; bila hanya tanggal produksi (skor negatif), kembalikan null
        val best = allCandidates
            .filter { it.score >= 0 }
            .maxWithOrNull(compareBy<Candidate> { it.score }.thenBy { it.result.timestampMs })

        return best?.result
    }

    private fun parseLineCandidates(line: String): List<Candidate> {
        val results = mutableListOf<Candidate>()
        val usedRanges = mutableListOf<IntRange>()

        fun overlaps(range: IntRange): Boolean =
            usedRanges.any { it.first <= range.last && range.first <= it.last }

        fun register(range: IntRange, timestampMs: Long?, matchedText: String, isMonthYearOnly: Boolean) {
            if (timestampMs == null || overlaps(range)) return
            usedRanges.add(range)
            results.add(Candidate(range, ParsedExpiryDate(timestampMs, matchedText.trim(), isMonthYearOnly), 0))
        }

        // 1. YYYY-MM-DD
        for (m in YMD_REGEX.findAll(line)) {
            val year = m.groupValues[1].toIntOrNull() ?: continue
            val month = m.groupValues[2].toIntOrNull() ?: continue
            val day = m.groupValues[3].toIntOrNull() ?: continue
            register(m.range, buildDateMs(year, month, day), m.value, false)
        }

        // 2. DD/MM/YYYY atau DD/MM/YY
        for (m in DMY_REGEX.findAll(line)) {
            val day = m.groupValues[1].toIntOrNull() ?: continue
            val month = m.groupValues[2].toIntOrNull() ?: continue
            val year = normalizeYear(m.groupValues[3]) ?: continue
            register(m.range, buildDateMs(year, month, day), m.value, false)
        }

        // 3. DD MMM YYYY / 05JAN27
        for (m in D_MON_Y_REGEX.findAll(line)) {
            val day = m.groupValues[1].toIntOrNull() ?: continue
            val month = parseMonthName(m.groupValues[2]) ?: continue
            val year = normalizeYear(m.groupValues[3]) ?: continue
            register(m.range, buildDateMs(year, month, day), m.value, false)
        }

        // 4. MMM DD, YYYY
        for (m in MON_D_Y_REGEX.findAll(line)) {
            val month = parseMonthName(m.groupValues[1]) ?: continue
            val day = m.groupValues[2].toIntOrNull() ?: continue
            val year = normalizeYear(m.groupValues[3]) ?: continue
            register(m.range, buildDateMs(year, month, day), m.value, false)
        }

        // 5. MMM YYYY / MEI 27 (diset ke hari terakhir bulan tsb)
        for (m in MON_Y_REGEX.findAll(line)) {
            val month = parseMonthName(m.groupValues[1]) ?: continue
            val year = normalizeYear(m.groupValues[2]) ?: continue
            register(m.range, buildDateMs(year, month, 1, useLastDayOfMonth = true), m.value, true)
        }

        // 6. MM/YYYY, MM/YY, atau MM YYYY (diset ke hari terakhir bulan tsb)
        for (m in MY_REGEX.findAll(line)) {
            val month = m.groupValues[1].toIntOrNull() ?: continue
            val yearRaw = m.groupValues[2].ifEmpty { m.groupValues[3] }
            val year = normalizeYear(yearRaw) ?: continue
            register(m.range, buildDateMs(year, month, 1, useLastDayOfMonth = true), m.value, true)
        }

        return results
    }

    private fun parseMonthName(raw: String): Int? =
        MONTH_MAP[raw.lowercase(Locale.ROOT)]

    private fun normalizeYear(raw: String): Int? {
        val value = raw.toIntOrNull() ?: return null
        return when {
            raw.length == 2 -> 2000 + value
            raw.length == 4 -> value
            else -> null
        }
    }

    private fun buildDateMs(
        year: Int,
        month: Int,
        day: Int,
        useLastDayOfMonth: Boolean = false
    ): Long? {
        if (year !in 2020..2045 || month !in 1..12) return null
        return try {
            val cal = Calendar.getInstance().apply {
                isLenient = false
                clear()
                set(Calendar.YEAR, year)
                set(Calendar.MONTH, month - 1)
                set(Calendar.DAY_OF_MONTH, 1)
            }
            val finalDay = if (useLastDayOfMonth) {
                cal.getActualMaximum(Calendar.DAY_OF_MONTH)
            } else {
                val maxDay = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
                if (day !in 1..maxDay) return null
                day
            }
            cal.set(Calendar.DAY_OF_MONTH, finalDay)
            cal.set(Calendar.HOUR_OF_DAY, 0)
            cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            cal.timeInMillis
        } catch (_: Exception) {
            null
        }
    }
}