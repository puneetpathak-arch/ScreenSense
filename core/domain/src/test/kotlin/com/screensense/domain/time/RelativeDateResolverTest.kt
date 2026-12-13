package com.screensense.domain.time

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class RelativeDateResolverTest {

    // Fixed anchor: Wednesday, 2026-12-16 14:30 IST (Asia/Kolkata)
    private val ist = ZoneId.of("Asia/Kolkata")
    private val anchorDate = LocalDate.of(2026, 12, 16)
    private val anchorMs = ZonedDateTime.of(anchorDate, LocalTime.of(14, 30), ist).toInstant().toEpochMilli()
    private val resolver = RelativeDateResolver(ist)

    @Test
    fun resolvesEnglishAndHinglishRelativeDates() {
        val fixtures = listOf(
            "Meeting today at 5pm" to Pair(LocalDate.of(2026, 12, 16), LocalTime.of(17, 0)),
            "aaj raat 9 baje call karte hain" to Pair(LocalDate.of(2026, 12, 16), LocalTime.of(21, 0)),
            "Team sync tomorrow 11am" to Pair(LocalDate.of(2026, 12, 17), LocalTime.of(11, 0)),
            "kal shaam 6 baje milte hain" to Pair(LocalDate.of(2026, 12, 17), LocalTime.of(18, 0)),
            "kl subah 8 bje office" to Pair(LocalDate.of(2026, 12, 17), LocalTime.of(8, 0)),
            "day after tomorrow 10:30 am" to Pair(LocalDate.of(2026, 12, 18), LocalTime.of(10, 30)),
            "parso dopahar 2 baje demo" to Pair(LocalDate.of(2026, 12, 18), LocalTime.of(14, 0)),
            "prs morning standup" to Pair(LocalDate.of(2026, 12, 18), LocalTime.of(9, 0)),
            "Dentist on Friday at 4:30 pm" to Pair(LocalDate.of(2026, 12, 18), LocalTime.of(16, 30)),
            "Sync on Monday 10:00" to Pair(LocalDate.of(2026, 12, 21), LocalTime.of(10, 0)),
            "Doctor visit on Wednesday morning" to Pair(LocalDate.of(2026, 12, 23), LocalTime.of(9, 0)),
            "Dinner Saturday evening" to Pair(LocalDate.of(2026, 12, 19), LocalTime.of(18, 0))
        )

        var correct = 0
        for ((text, expected) in fixtures) {
            val resolved = resolver.resolve(text, anchorMs)
            assertNotNull("Expected non-null for: $text", resolved)
            if (resolved!!.date == expected.first && resolved.time == expected.second) {
                correct++
            }
            assertEquals("Date mismatch for '$text'", expected.first, resolved.date)
            assertEquals("Time mismatch for '$text'", expected.second, resolved.time)
        }
        assertEquals(fixtures.size, correct)
    }

    @Test
    fun returnsNullWhenNoDateOrTimeCuePresent() {
        assertNull(resolver.resolve("theek hai bhai", anchorMs))
        assertNull(resolver.resolve("great work on the deck", anchorMs))
    }

    @Test
    fun anchorsStrictlyToMessageTimestampNotSystemClock() {
        val pastAnchor = ZonedDateTime.of(LocalDate.of(2025, 1, 10), LocalTime.of(10, 0), ist).toInstant().toEpochMilli()
        val resolved = resolver.resolve("kal subah 9 baje", pastAnchor)
        assertNotNull(resolved)
        assertEquals(LocalDate.of(2025, 1, 11), resolved!!.date)
        assertEquals(LocalTime.of(9, 0), resolved.time)
    }
}
