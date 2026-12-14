package com.screensense.domain.time

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class DocumentDateExtractorTest {

    private val ist = ZoneId.of("Asia/Kolkata")
    private val anchorMs = ZonedDateTime.of(
        LocalDate.of(2026, 12, 14),
        LocalTime.of(10, 0),
        ist
    ).toInstant().toEpochMilli()

    @Test
    fun extractsMultipleDatesAcrossFormatsAndTimeRanges() {
        val sampleDoc = """
            Semester Final Timetable
            18 Dec 2026 - CS301 Operating Systems Exam 10:00 am - 12:30 pm
            20/12/2026 | Project Viva Submission
            2026-12-22: Fee Installment Due
            Dec 24, 2026 - Winter Break Begins 9:00 am
        """.trimIndent()

        val items = DocumentDateExtractor.extractAll(sampleDoc, anchorMs)
        assertEquals(4, items.size)

        assertTrue(items[0].title.contains("Operating Systems Exam"))
        assertFalse(items[0].allDay)
        assertEquals(150L * 60_000L, items[0].endEpochMs - items[0].startEpochMs)
        assertEquals(
            LocalDate.of(2026, 12, 18),
            Instant.ofEpochMilli(items[0].startEpochMs).atZone(ist).toLocalDate()
        )

        assertEquals("Project Viva Submission", items[1].title)
        assertTrue(items[1].allDay)

        assertEquals("Fee Installment Due", items[2].title)
        assertTrue(items[2].allDay)

        assertEquals("Winter Break Begins", items[3].title)
        assertFalse(items[3].allDay)
        assertEquals(60L * 60_000L, items[3].endEpochMs - items[3].startEpochMs)
    }

    @Test
    fun extractsEventNamesFromMultiLineAndTwoColumnOcrLayouts() {
        val multiLineTitleBefore = """
            Operating Systems Exam
            18 Dec 2026
            10:00 am - 12:30 pm
            Database Systems Exam
            20 Dec 2026
        """.trimIndent()

        val itemsBefore = DocumentDateExtractor.extractAll(multiLineTitleBefore, anchorMs)
        assertEquals(2, itemsBefore.size)
        assertEquals("Operating Systems Exam", itemsBefore[0].title)
        assertFalse(itemsBefore[0].allDay)
        assertEquals("Database Systems Exam", itemsBefore[1].title)
        assertTrue(itemsBefore[1].allDay)

        val ocrColumnar = """
            Date
            18 Dec 2026
            20 Dec 2026
            Event
            Republic Day Rehearsal
            Annual Sports Day
        """.trimIndent()

        val itemsCol = DocumentDateExtractor.extractAll(ocrColumnar, anchorMs)
        assertEquals(2, itemsCol.size)
        assertEquals("Republic Day Rehearsal", itemsCol[0].title)
        assertEquals("Annual Sports Day", itemsCol[1].title)
    }

    @Test
    fun handlesDateLabelPrefixAndMultipleDatesOnOneLine() {
        val text = """
            Project Submission: Date: 19 Dec 2026
            Winter Holidays: 25 Dec 2026, 26 Dec 2026
        """.trimIndent()

        val items = DocumentDateExtractor.extractAll(text, anchorMs)
        assertEquals(3, items.size)
        assertEquals("Project Submission", items[0].title)
        assertEquals("Winter Holidays", items[1].title)
        assertEquals("Winter Holidays", items[2].title)
    }

    @Test
    fun deduplicatesIdenticalEntriesAndIgnoresUndatedLines() {
        val text = """
            Instructions: Bring ID card.
            18 Dec 2026 - Mathematics Exam
            18 Dec 2026 - Mathematics Exam
            No date on this line
        """.trimIndent()

        val items = DocumentDateExtractor.extractAll(text, anchorMs)
        assertEquals(1, items.size)
        assertEquals("Mathematics Exam", items[0].title)
    }
}
