package com.screensense.domain.time

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.Month
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

data class ExtractedDateItem(
    val id: String,
    val title: String,
    val startEpochMs: Long,
    val endEpochMs: Long,
    val allDay: Boolean,
    val dateLabel: String,
    val rawLine: String
)

/**
 * Pure-Kotlin deterministic multi-date extractor for documents (PDF timetables, schedules,
 * fee receipts, itineraries, screenshots).
 *
 * Handles:
 * - Inline dates + titles (`18 Dec 2026 - OS Exam 10:00 am - 12:30 pm`)
 * - Multi-line PDF/OCR rows (`OS Exam\n18 Dec 2026` AND `18 Dec 2026\nOS Exam`)
 * - Two-column OCR blocks (`K` date lines followed/preceded by `K` title lines)
 * - Multiple dates on one line (`Holidays: 25 Dec 2026, 26 Dec 2026`)
 */
object DocumentDateExtractor {
    private val IST_ZONE: ZoneId = ZoneId.of("Asia/Kolkata")
    private val LABEL_DATE_ONLY = DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.ENGLISH)
    private val LABEL_DATE_TIME = DateTimeFormatter.ofPattern("EEE, d MMM yyyy · h:mm a", Locale.ENGLISH)

    private val MONTH_MAP = mapOf(
        "jan" to Month.JANUARY, "january" to Month.JANUARY,
        "feb" to Month.FEBRUARY, "february" to Month.FEBRUARY,
        "mar" to Month.MARCH, "march" to Month.MARCH,
        "apr" to Month.APRIL, "april" to Month.APRIL,
        "may" to Month.MAY,
        "jun" to Month.JUNE, "june" to Month.JUNE,
        "jul" to Month.JULY, "july" to Month.JULY,
        "aug" to Month.AUGUST, "august" to Month.AUGUST,
        "sep" to Month.SEPTEMBER, "sept" to Month.SEPTEMBER, "september" to Month.SEPTEMBER,
        "oct" to Month.OCTOBER, "october" to Month.OCTOBER,
        "nov" to Month.NOVEMBER, "november" to Month.NOVEMBER,
        "dec" to Month.DECEMBER, "december" to Month.DECEMBER
    )

    private val ISO_DATE_REGEX = Regex("""\b(20\d{2})[-/](0?[1-9]|1[0-2])[-/](0?[1-9]|[12]\d|3[01])\b""")
    private val DMY_WORD_REGEX = Regex(
        """(?i)\b(0?[1-9]|[12]\d|3[01])(?:st|nd|rd|th)?[\s,/-]+(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|sep(?:t(?:ember)?)|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)(?:[\s,/-]+(20\d{2}|\d{2}))?\b"""
    )
    private val MDY_WORD_REGEX = Regex(
        """(?i)\b(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|sep(?:t(?:ember)?)|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)[\s.]+(0?[1-9]|[12]\d|3[01])(?:st|nd|rd|th)?(?:[\s,]+(20\d{2}))?\b"""
    )
    private val DMY_NUMERIC_REGEX = Regex("""\b(0?[1-9]|[12]\d|3[01])[-/](0?[1-9]|1[0-2])[-/](20\d{2}|\d{2})\b""")

    private val TIME_RANGE_REGEX = Regex(
        """(?i)\b(\d{1,2})(?::(\d{2}))?\s*(a\.?m\.?|p\.?m\.?)?\s*(?:-|–|—|to)\s*(\d{1,2})(?::(\d{2}))?\s*(a\.?m\.?|p\.?m\.?)?\b"""
    )
    private val SINGLE_TIME_REGEX = Regex(
        """(?i)\b(\d{1,2})(?::(\d{2}))?\s*(a\.?m\.?|p\.?m\.?|baje|bje)\b|\b([01]?\d|2[0-3]):([0-5]\d)\b"""
    )

    private val GENERIC_LABEL_REGEX = Regex(
        """(?i)^(?:date|dates|dated|on|when|day|days|time|timing|timings|schedule|timetable|calendar|event|events|subject|subjects|particulars|description|details|remarks|sr\.?\s*no\.?|sl\.?\s*no\.?|s\.?\s*no\.?|page\s*\d+(?:\s*of\s*\d+)?|\d+[.)]?)$"""
    )

    private val LEADING_DATE_PREFIX_REGEX = Regex("""(?i)^(?:dated?|on)\s*[:\-–—]\s*""")

    private data class DateMatch(
        val date: LocalDate,
        val matchedText: String,
        val range: IntRange
    )

    private data class ParsedLine(
        val index: Int,
        val raw: String,
        val dateMatches: List<DateMatch>,
        val startTime: LocalTime?,
        val endTime: LocalTime?,
        val matchedTimeText: String?,
        val inlineTitle: String,
        val isPureTimeLine: Boolean,
        val isDescriptiveCandidate: Boolean,
        val isSectionHeader: Boolean
    )

    fun extractAll(
        text: String,
        anchorTimestampMs: Long,
        maxItems: Int = 50
    ): List<ExtractedDateItem> {
        if (text.isBlank()) return emptyList()
        val anchorDate = Instant.ofEpochMilli(anchorTimestampMs).atZone(IST_ZONE).toLocalDate()
        val rawLines = text.lines()
            .flatMap { it.split(';') }
            .map { it.replace(Regex("""\s+"""), " ").trim() }
            .filter { it.isNotBlank() }

        if (rawLines.isEmpty()) return emptyList()

        val parsedLines = rawLines.mapIndexed { idx, line ->
            val dates = findAllDates(line, anchorDate)
            val (st, et, timeText) = parseTimes(line)
            val inline = if (dates.isNotEmpty()) {
                buildInlineTitle(line, dates.map { it.matchedText }, timeText)
            } else {
                ""
            }
            val cleanedWithoutTime = stripTimeAndNoise(line, timeText)
            val pureTime = dates.isEmpty() && st != null && cleanedWithoutTime.isBlank()
            val isGenericOnly = GENERIC_LABEL_REGEX.matches(line)
            val descriptive = dates.isEmpty() &&
                !pureTime &&
                !isGenericOnly &&
                line.any { it.isLetter() } &&
                line.length >= 3
            val sectionHeader = dates.isEmpty() &&
                !pureTime &&
                isGenericOnly

            ParsedLine(
                index = idx,
                raw = line,
                dateMatches = dates,
                startTime = st,
                endTime = et,
                matchedTimeText = timeText,
                inlineTitle = inline,
                isPureTimeLine = pureTime,
                isDescriptiveCandidate = descriptive,
                isSectionHeader = sectionHeader
            )
        }

        val consumedTitleLines = BooleanArray(parsedLines.size)
        val pairedTitles = HashMap<Int, String>()
        val pairedTimes = HashMap<Int, Triple<LocalTime?, LocalTime?, String?>>()

        // Pass 1: Detect 2-column OCR blocks (run of >= 2 blank-title date lines paired with >= K descriptive lines)
        var i = 0
        while (i < parsedLines.size) {
            val line = parsedLines[i]
            if (line.dateMatches.isNotEmpty() && line.inlineTitle.isBlank()) {
                var j = i
                while (j < parsedLines.size && parsedLines[j].dateMatches.isNotEmpty() && parsedLines[j].inlineTitle.isBlank()) {
                    j++
                }
                val runLen = j - i
                if (runLen >= 2) {
                    val nextBlock = collectDescriptiveBlockAfter(parsedLines, j, runLen, consumedTitleLines)
                    if (nextBlock.size == runLen) {
                        for (k in 0 until runLen) {
                            pairedTitles[i + k] = nextBlock[k].raw
                            consumedTitleLines[nextBlock[k].index] = true
                        }
                    } else {
                        val prevBlock = collectDescriptiveBlockBefore(parsedLines, i, runLen, consumedTitleLines)
                        if (prevBlock.size == runLen) {
                            for (k in 0 until runLen) {
                                pairedTitles[i + k] = prevBlock[k].raw
                                consumedTitleLines[prevBlock[k].index] = true
                            }
                        }
                    }
                }
                i = j
            } else {
                i++
            }
        }

        // Pass 2: Pair individual blank-title date lines with adjacent time / title lines
        var lastDocHeading: String? = null
        for (idx in parsedLines.indices) {
            val p = parsedLines[idx]
            if (p.isDescriptiveCandidate && !p.isSectionHeader && lastDocHeading == null && idx <= 2) {
                lastDocHeading = p.raw
            }
            if (p.dateMatches.isEmpty()) continue

            // Check adjacent pure-time line if date line itself lacked a time
            if (p.startTime == null) {
                val next = parsedLines.getOrNull(idx + 1)
                if (next != null && next.isPureTimeLine && !consumedTitleLines[next.index]) {
                    pairedTimes[idx] = Triple(next.startTime, next.endTime, next.matchedTimeText)
                    consumedTitleLines[next.index] = true
                }
            }

            if (p.inlineTitle.isNotBlank() || pairedTitles.containsKey(idx)) continue

            val prev = findNearestUnusedDescriptive(parsedLines, idx - 1, -1, consumedTitleLines, maxStep = 2)
            val next = findNearestUnusedDescriptive(parsedLines, idx + 1, +1, consumedTitleLines, maxStep = 2)
            val nextOwnedByFollowingDate = next != null &&
                parsedLines.getOrNull(next.index + 1)?.dateMatches?.isNotEmpty() == true

            val chosen = when {
                prev != null && (next == null || nextOwnedByFollowingDate) -> prev
                next != null -> next
                prev != null -> prev
                else -> null
            }

            if (chosen != null) {
                pairedTitles[idx] = chosen.raw
                consumedTitleLines[chosen.index] = true
            }
        }

        val results = mutableListOf<ExtractedDateItem>()
        val seenKeys = mutableSetOf<String>()

        for (p in parsedLines) {
            if (results.size >= maxItems) break
            if (p.dateMatches.isEmpty()) continue

            val timeTriple = pairedTimes[p.index] ?: Triple(p.startTime, p.endTime, p.matchedTimeText)
            val startTime = timeTriple.first
            val endTime = timeTriple.second

            // If multiple dates appear on one line, try per-segment titles first, falling back to shared title
            val perDateTitles = resolveTitlesForLineDates(
                line = p.raw,
                dates = p.dateMatches,
                timeText = timeTriple.third,
                sharedFallbackTitle = p.inlineTitle.ifBlank {
                    pairedTitles[p.index]
                        ?: lastDocHeading?.takeIf { it.length in 3..64 }
                        ?: ""
                }
            )

            for ((dateIdx, dm) in p.dateMatches.withIndex()) {
                if (results.size >= maxItems) break

                val allDay = startTime == null
                val startZdt = ZonedDateTime.of(
                    dm.date,
                    startTime ?: LocalTime.of(9, 0),
                    IST_ZONE
                )
                val endZdt = if (allDay) {
                    startZdt.plusDays(1)
                } else if (endTime != null && endTime.isAfter(startTime)) {
                    ZonedDateTime.of(dm.date, endTime, IST_ZONE)
                } else {
                    startZdt.plusHours(1)
                }

                val cleanTitle = perDateTitles.getOrElse(dateIdx) { "" }
                    .ifBlank { "Event (${LABEL_DATE_ONLY.format(dm.date)})" }
                    .take(96)

                val dedupKey = "${dm.date}|${startTime ?: "ALLDAY"}|${cleanTitle.lowercase(Locale.ENGLISH)}"
                if (!seenKeys.add(dedupKey)) continue

                val label = if (allDay) {
                    "${LABEL_DATE_ONLY.format(dm.date)} · All day"
                } else {
                    val base = LABEL_DATE_TIME.format(startZdt)
                    if (endTime != null && endTime.isAfter(startTime)) {
                        val endFmt = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH).format(endZdt)
                        "$base – $endFmt"
                    } else {
                        base
                    }
                }

                results.add(
                    ExtractedDateItem(
                        id = "docdate-${p.index}-$dateIdx-${dm.date}",
                        title = cleanTitle,
                        startEpochMs = startZdt.toInstant().toEpochMilli(),
                        endEpochMs = endZdt.toInstant().toEpochMilli(),
                        allDay = allDay,
                        dateLabel = label,
                        rawLine = p.raw
                    )
                )
            }
        }
        return results
    }

    private fun collectDescriptiveBlockAfter(
        lines: List<ParsedLine>,
        startIdx: Int,
        needed: Int,
        consumed: BooleanArray
    ): List<ParsedLine> {
        var idx = startIdx
        if (idx < lines.size && lines[idx].isSectionHeader) idx++
        val block = mutableListOf<ParsedLine>()
        while (idx < lines.size && block.size < needed) {
            val candidate = lines[idx]
            if (!candidate.isDescriptiveCandidate || consumed[candidate.index]) break
            block.add(candidate)
            idx++
        }
        return block
    }

    private fun collectDescriptiveBlockBefore(
        lines: List<ParsedLine>,
        runStartIdx: Int,
        needed: Int,
        consumed: BooleanArray
    ): List<ParsedLine> {
        var idx = runStartIdx - 1
        if (idx >= 0 && lines[idx].isSectionHeader) idx--
        val reversed = mutableListOf<ParsedLine>()
        while (idx >= 0 && reversed.size < needed) {
            val candidate = lines[idx]
            if (!candidate.isDescriptiveCandidate || consumed[candidate.index]) break
            reversed.add(candidate)
            idx--
        }
        return reversed.reversed()
    }

    private fun findNearestUnusedDescriptive(
        lines: List<ParsedLine>,
        startIdx: Int,
        step: Int,
        consumed: BooleanArray,
        maxStep: Int
    ): ParsedLine? {
        var idx = startIdx
        var steps = 0
        while (idx in lines.indices && steps < maxStep) {
            val candidate = lines[idx]
            if (candidate.dateMatches.isNotEmpty()) return null
            if (candidate.isDescriptiveCandidate && !consumed[candidate.index]) {
                return candidate
            }
            if (!candidate.isPureTimeLine && !candidate.isSectionHeader) {
                return null
            }
            idx += step
            steps++
        }
        return null
    }

    private fun resolveTitlesForLineDates(
        line: String,
        dates: List<DateMatch>,
        timeText: String?,
        sharedFallbackTitle: String
    ): List<String> {
        if (dates.size == 1) {
            return listOf(sharedFallbackTitle)
        }
        val segments = line.split(',')
        if (segments.size == dates.size) {
            val mapped = dates.mapIndexed { idx, dm ->
                buildInlineTitle(segments[idx], listOf(dm.matchedText), timeText)
                    .ifBlank { sharedFallbackTitle }
            }
            if (mapped.any { it.isNotBlank() }) return mapped
        }
        return List(dates.size) { sharedFallbackTitle }
    }

    private fun findAllDates(line: String, anchorDate: LocalDate): List<DateMatch> {
        val candidates = mutableListOf<DateMatch>()

        ISO_DATE_REGEX.findAll(line).forEach { m ->
            safeDate(
                m.groupValues[1].toIntOrNull(),
                m.groupValues[2].toIntOrNull(),
                m.groupValues[3].toIntOrNull()
            )?.let { candidates.add(DateMatch(it, m.value, m.range)) }
        }

        DMY_WORD_REGEX.findAll(line).forEach { m ->
            val day = m.groupValues[1].toIntOrNull()
            val month = MONTH_MAP[m.groupValues[2].lowercase(Locale.ENGLISH)]?.value
            val year = resolveYear(m.groupValues[3], month, day, anchorDate)
            safeDate(year, month, day)?.let { candidates.add(DateMatch(it, m.value, m.range)) }
        }

        MDY_WORD_REGEX.findAll(line).forEach { m ->
            val month = MONTH_MAP[m.groupValues[1].lowercase(Locale.ENGLISH)]?.value
            val day = m.groupValues[2].toIntOrNull()
            val year = resolveYear(m.groupValues[3], month, day, anchorDate)
            safeDate(year, month, day)?.let { candidates.add(DateMatch(it, m.value, m.range)) }
        }

        DMY_NUMERIC_REGEX.findAll(line).forEach { m ->
            val day = m.groupValues[1].toIntOrNull()
            val month = m.groupValues[2].toIntOrNull()
            val year = resolveYear(m.groupValues[3], month, day, anchorDate)
            safeDate(year, month, day)?.let { candidates.add(DateMatch(it, m.value, m.range)) }
        }

        // Keep non-overlapping matches sorted by start offset
        val sorted = candidates.sortedBy { it.range.first }
        val nonOverlapping = mutableListOf<DateMatch>()
        for (c in sorted) {
            val overlaps = nonOverlapping.any { existing ->
                c.range.first <= existing.range.last && existing.range.first <= c.range.last
            }
            if (!overlaps) nonOverlapping.add(c)
        }
        return nonOverlapping
    }

    private fun resolveYear(rawYear: String, month: Int?, day: Int?, anchorDate: LocalDate): Int {
        if (rawYear.isNotBlank()) {
            val y = rawYear.toIntOrNull() ?: return anchorDate.year
            return if (y < 100) 2000 + y else y
        }
        if (month == null || day == null) return anchorDate.year
        val sameYear = safeDate(anchorDate.year, month, day) ?: return anchorDate.year
        return if (sameYear.isBefore(anchorDate.minusMonths(2))) {
            anchorDate.year + 1
        } else {
            anchorDate.year
        }
    }

    private fun safeDate(year: Int?, month: Int?, day: Int?): LocalDate? {
        if (year == null || month == null || day == null) return null
        return runCatching { LocalDate.of(year, month, day) }.getOrNull()
    }

    private fun parseTimes(line: String): Triple<LocalTime?, LocalTime?, String?> {
        TIME_RANGE_REGEX.find(line)?.let { m ->
            val sh = m.groupValues[1].toIntOrNull()
            val sm = m.groupValues[2].toIntOrNull() ?: 0
            val sSuffix = m.groupValues[3]
            val eh = m.groupValues[4].toIntOrNull()
            val em = m.groupValues[5].toIntOrNull() ?: 0
            val eSuffix = m.groupValues[6]

            val effectiveStartSuffix = sSuffix.ifBlank { eSuffix }
            val start = toLocalTime(sh, sm, effectiveStartSuffix)
            val end = toLocalTime(eh, em, eSuffix)
            if (start != null && (sSuffix.isNotBlank() || eSuffix.isNotBlank() || m.groupValues[2].isNotBlank())) {
                return Triple(start, end, m.value)
            }
        }

        SINGLE_TIME_REGEX.find(line)?.let { m ->
            val time = if (m.groupValues[1].isNotEmpty()) {
                val h = m.groupValues[1].toIntOrNull()
                val min = m.groupValues[2].toIntOrNull() ?: 0
                toLocalTime(h, min, m.groupValues[3])
            } else {
                val h = m.groupValues[4].toIntOrNull()
                val min = m.groupValues[5].toIntOrNull() ?: 0
                toLocalTime(h, min, "")
            }
            if (time != null) return Triple(time, null, m.value)
        }

        return Triple(null, null, null)
    }

    private fun toLocalTime(rawHour: Int?, minute: Int, suffix: String): LocalTime? {
        if (rawHour == null || minute !in 0..59) return null
        val cleanSuffix = suffix.lowercase(Locale.ENGLISH).replace(".", "")
        val hour24 = when {
            cleanSuffix == "am" -> {
                if (rawHour !in 1..12) return null
                if (rawHour == 12) 0 else rawHour
            }
            cleanSuffix == "pm" -> {
                if (rawHour !in 1..12) return null
                if (rawHour == 12) 12 else rawHour + 12
            }
            cleanSuffix == "baje" || cleanSuffix == "bje" -> {
                if (rawHour !in 0..23) return null
                rawHour
            }
            else -> {
                if (rawHour !in 0..23) return null
                rawHour
            }
        }
        return LocalTime.of(hour24, minute)
    }

    private fun stripTimeAndNoise(line: String, matchedTime: String?): String {
        var cleaned = line
        if (!matchedTime.isNullOrBlank()) {
            cleaned = cleaned.replace(matchedTime, " ")
        }
        return cleaned
            .replace(Regex("""(?i)\b(?:mon|tue|tues|wed|thu|thurs|fri|sat|sun)(?:day)?\b[,\s:-]*"""), " ")
            .replace(Regex("""^[\s|:•–—,-]+|[\s|:•–—,-]+$"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    private fun buildInlineTitle(
        line: String,
        matchedDates: List<String>,
        matchedTime: String?
    ): String {
        var cleaned = line
        for (d in matchedDates) {
            cleaned = cleaned.replace(d, " ")
        }
        if (!matchedTime.isNullOrBlank()) {
            cleaned = cleaned.replace(matchedTime, " ")
        }
        cleaned = cleaned
            .replace(Regex("""(?i)\b(?:mon|tue|tues|wed|thu|thurs|fri|sat|sun)(?:day)?\b[,\s:-]*"""), " ")
            .replace(Regex("""^\s*\d{1,2}[.)]\s+"""), " ")
            .replace(Regex("""^[\s|:•–—,-]+|[\s|:•–—,-]+$"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .replace(LEADING_DATE_PREFIX_REGEX, "")
            .replace(Regex("""(?i)[\s|:•–—,-]*\b(?:dated?|on)\s*[:\-–—]*$"""), "")
            .replace(Regex("""^[\s|:•–—,-]+|[\s|:•–—,-]+$"""), "")
            .trim()

        if (GENERIC_LABEL_REGEX.matches(cleaned)) return ""
        return cleaned.take(96)
    }
}
