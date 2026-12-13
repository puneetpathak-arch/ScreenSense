package com.screensense.domain.time

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters

data class ResolvedDateTime(
    val date: LocalDate,
    val time: LocalTime?,
    val epochMs: Long,
    val matchedDateToken: String?,
    val matchedTimeToken: String?
)

/**
 * Resolves English and Romanized Hinglish relative date/time phrases anchored strictly
 * to [messageTimestampMs] in [zoneId] (default: Asia/Kolkata).
 * Never reads System.currentTimeMillis().
 */
class RelativeDateResolver(
    private val zoneId: ZoneId = DEFAULT_ZONE
) {
    companion object {
        val DEFAULT_ZONE: ZoneId = ZoneId.of("Asia/Kolkata")

        private val DAY_AFTER_REGEX = Regex(
            """\b(day[\s-]+after(?:\s+tomorrow)?|parso|parson|prs|परसों)\b""",
            RegexOption.IGNORE_CASE
        )
        private val TOMORROW_REGEX = Regex(
            """\b(tomorrow|tmrw|tmr|kal|kl|कल)\b""",
            RegexOption.IGNORE_CASE
        )
        private val TODAY_REGEX = Regex(
            """\b(today|aaj|aj|tonight|आज)\b""",
            RegexOption.IGNORE_CASE
        )
        private val WEEKDAY_REGEX = Regex(
            """\b(?:(next)\s+)?(monday|mon|tuesday|tues|tue|wednesday|wed|thursday|thurs|thur|thu|friday|fri|saturday|sat|sunday|sun)\b""",
            RegexOption.IGNORE_CASE
        )

        // Explicit 12h/24h/baje times: e.g., "4pm", "4:30 pm", "16:30", "7 baje", "7:30 bje"
        private val EXPLICIT_TIME_REGEX = Regex(
            """\b(\d{1,2})(?::(\d{2}))?\s*(a\.?m\.?|p\.?m\.?|baje|bje|बजे)\b|\b([01]?\d|2[0-3]):([0-5]\d)\b""",
            RegexOption.IGNORE_CASE
        )

        private val MORNING_REGEX = Regex("""\b(morning|subah|subh|सुबह)\b""", RegexOption.IGNORE_CASE)
        private val AFTERNOON_REGEX = Regex("""\b(afternoon|dopahar|dophr|दोपहर)\b""", RegexOption.IGNORE_CASE)
        private val EVENING_REGEX = Regex("""\b(evening|shaam|sham|शाम)\b""", RegexOption.IGNORE_CASE)
        private val NIGHT_REGEX = Regex("""\b(night|tonight|raat|rat|रात)\b""", RegexOption.IGNORE_CASE)

        private val WEEKDAY_MAP = mapOf(
            "monday" to DayOfWeek.MONDAY, "mon" to DayOfWeek.MONDAY,
            "tuesday" to DayOfWeek.TUESDAY, "tues" to DayOfWeek.TUESDAY, "tue" to DayOfWeek.TUESDAY,
            "wednesday" to DayOfWeek.WEDNESDAY, "wed" to DayOfWeek.WEDNESDAY,
            "thursday" to DayOfWeek.THURSDAY, "thurs" to DayOfWeek.THURSDAY,
            "thur" to DayOfWeek.THURSDAY, "thu" to DayOfWeek.THURSDAY,
            "friday" to DayOfWeek.FRIDAY, "fri" to DayOfWeek.FRIDAY,
            "saturday" to DayOfWeek.SATURDAY, "sat" to DayOfWeek.SATURDAY,
            "sunday" to DayOfWeek.SUNDAY, "sun" to DayOfWeek.SUNDAY
        )
    }

    fun resolve(text: String, messageTimestampMs: Long): ResolvedDateTime? {
        val anchorDate = Instant.ofEpochMilli(messageTimestampMs).atZone(zoneId).toLocalDate()

        var resolvedDate: LocalDate? = null
        var matchedDateToken: String? = null

        val dayAfterMatch = DAY_AFTER_REGEX.find(text)
        val tomorrowMatch = TOMORROW_REGEX.find(text)
        val todayMatch = TODAY_REGEX.find(text)
        val weekdayMatch = WEEKDAY_REGEX.find(text)

        when {
            dayAfterMatch != null -> {
                resolvedDate = anchorDate.plusDays(2)
                matchedDateToken = dayAfterMatch.value.lowercase()
            }
            tomorrowMatch != null -> {
                resolvedDate = anchorDate.plusDays(1)
                matchedDateToken = tomorrowMatch.value.lowercase()
            }
            todayMatch != null -> {
                resolvedDate = anchorDate
                matchedDateToken = todayMatch.value.lowercase()
            }
            weekdayMatch != null -> {
                val isNext = weekdayMatch.groupValues[1].isNotEmpty()
                val dayToken = weekdayMatch.groupValues[2].lowercase()
                val targetDow = WEEKDAY_MAP[dayToken]
                if (targetDow != null) {
                    val upcoming = anchorDate.with(TemporalAdjusters.next(targetDow))
                    resolvedDate = if (isNext && upcoming.toEpochDay() - anchorDate.toEpochDay() < 7) {
                        // "next Thursday" when today is Mon-Wed still means next week's Thursday if user meant +7?
                        // Keep deterministic rule: if targetDow is strictly after today in same week, upcoming;
                        // wait: upcoming is already the next occurrence (1..7 days ahead).
                        upcoming
                    } else {
                        upcoming
                    }
                    matchedDateToken = weekdayMatch.value.lowercase()
                }
            }
        }

        val partOfDay = detectPartOfDay(text)
        val timeResolution = parseTime(text, partOfDay)

        if (resolvedDate == null && timeResolution == null) {
            return null
        }

        val finalDate = resolvedDate ?: anchorDate
        val finalTime = timeResolution?.first
        val zdt = ZonedDateTime.of(finalDate, finalTime ?: LocalTime.of(9, 0), zoneId)

        return ResolvedDateTime(
            date = finalDate,
            time = finalTime,
            epochMs = zdt.toInstant().toEpochMilli(),
            matchedDateToken = matchedDateToken,
            matchedTimeToken = timeResolution?.second
        )
    }

    private enum class PartOfDay(val defaultHour: Int) {
        MORNING(9), AFTERNOON(14), EVENING(18), NIGHT(21)
    }

    private fun detectPartOfDay(text: String): PartOfDay? = when {
        MORNING_REGEX.containsMatchIn(text) -> PartOfDay.MORNING
        AFTERNOON_REGEX.containsMatchIn(text) -> PartOfDay.AFTERNOON
        EVENING_REGEX.containsMatchIn(text) -> PartOfDay.EVENING
        NIGHT_REGEX.containsMatchIn(text) -> PartOfDay.NIGHT
        else -> null
    }

    private fun parseTime(text: String, partOfDay: PartOfDay?): Pair<LocalTime, String>? {
        val explicit = EXPLICIT_TIME_REGEX.find(text)
        if (explicit != null) {
            val h12Raw = explicit.groupValues[1]
            if (h12Raw.isNotEmpty()) {
                var hour = h12Raw.toIntOrNull() ?: return null
                val minute = explicit.groupValues[2].toIntOrNull() ?: 0
                val suffix = explicit.groupValues[3].lowercase().replace(".", "")
                if (minute !in 0..59) return null
                when {
                    suffix == "pm" -> {
                        if (hour !in 1..12) return null
                        if (hour < 12) hour += 12
                    }
                    suffix == "am" -> {
                        if (hour !in 1..12) return null
                        if (hour == 12) hour = 0
                    }
                    else -> { // baje / bje
                        if (hour !in 0..23) return null
                        hour = applyPartOfDayDisambiguation(hour, partOfDay)
                    }
                }
                return LocalTime.of(hour, minute) to explicit.value.lowercase()
            } else {
                var hour = explicit.groupValues[4].toIntOrNull() ?: return null
                val minute = explicit.groupValues[5].toIntOrNull() ?: return null
                if (hour !in 0..23 || minute !in 0..59) return null
                if (hour in 1..11) {
                    hour = applyPartOfDayDisambiguation(hour, partOfDay)
                }
                return LocalTime.of(hour, minute) to explicit.value.lowercase()
            }
        }

        if (partOfDay != null) {
            val token = when (partOfDay) {
                PartOfDay.MORNING -> MORNING_REGEX.find(text)?.value?.lowercase() ?: "morning"
                PartOfDay.AFTERNOON -> AFTERNOON_REGEX.find(text)?.value?.lowercase() ?: "afternoon"
                PartOfDay.EVENING -> EVENING_REGEX.find(text)?.value?.lowercase() ?: "evening"
                PartOfDay.NIGHT -> NIGHT_REGEX.find(text)?.value?.lowercase() ?: "night"
            }
            return LocalTime.of(partOfDay.defaultHour, 0) to token
        }

        return null
    }

    private fun applyPartOfDayDisambiguation(hour: Int, partOfDay: PartOfDay?): Int {
        return when (partOfDay) {
            PartOfDay.AFTERNOON, PartOfDay.EVENING -> if (hour in 1..11) hour + 12 else hour
            PartOfDay.NIGHT -> when {
                hour in 6..11 -> hour + 12
                hour == 12 -> 0
                else -> hour
            }
            PartOfDay.MORNING -> if (hour == 12) 0 else hour
            null -> hour
        }
    }
}
