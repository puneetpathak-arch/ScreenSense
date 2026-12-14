package com.screensense.domain.action

import com.screensense.domain.model.ParsedResult
import com.screensense.domain.model.Tier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class ActionPlannerTest {

    private val istZone = ZoneId.of("Asia/Kolkata")
    private val sampleEpochMs = LocalDateTime.of(2026, 12, 18, 6, 15)
        .atZone(istZone).toInstant().toEpochMilli()
    private val fixedNowMs = LocalDateTime.of(2026, 12, 14, 14, 30)
        .atZone(istZone).toInstant().toEpochMilli()

    @Test
    fun sizeNeverExceedsThreeAcrossAllSubtypes() {
        val inputs: List<ParsedResult> = listOf(
            ParsedResult.Event("Design sync", sampleEpochMs, sampleEpochMs + 3600_000L, "Meet", Tier.CLOUD, 0.9f, 50L),
            ParsedResult.Ticket("IRCTC", "2451829301", sampleEpochMs, "BLR", "DEL", Tier.ON_DEVICE, 0.9f, 100L),
            ParsedResult.Bill("BESCOM", 1450.0, "2026-12-20", "INV-9001", Tier.CLOUD, 0.88f, 80L),
            ParsedResult.Task("Submit report", sampleEpochMs, Tier.CLOUD, 0.85f, 40L),
            ParsedResult.NeedsManualEdit("Malformed JSON", Tier.CLOUD, 0f, 30L)
        )

        for (result in inputs) {
            val actions = ActionPlanner.plan(result, nowMs = fixedNowMs)
            assertTrue("Expected <= 3 actions for $result, got ${actions.size}", actions.size <= 3)
        }
    }

    @Test
    fun ticketEmitsCopyPnrAndFormattedShareSummaryWhenAlarmNotPlanned() {
        val ticket = ParsedResult.Ticket(
            provider = "IRCTC",
            pnr = "2451829301",
            departureEpochMs = sampleEpochMs,
            origin = "BLR",
            destination = "DEL",
            tier = Tier.ON_DEVICE,
            confidence = 0.94f,
            latencyMs = 120L
        )

        // When alarm window is in the past relative to nowMs, ShareSummary fits in top 3
        val actions = ActionPlanner.plan(ticket, nowMs = sampleEpochMs)
        assertEquals(3, actions.size)
        assertTrue(actions[0] is ActionCommand.AddCalendarEvent)

        val copy = actions.filterIsInstance<ActionCommand.CopyText>().single()
        assertEquals("Copy PNR", copy.label)
        assertEquals("2451829301", copy.value)
        assertFalse(copy.sensitive)

        val share = actions.filterIsInstance<ActionCommand.ShareSummary>().single()
        assertTrue(share.text.contains("IRCTC"))
        assertTrue(share.text.contains("PNR 2451829301"))
        assertTrue(share.text.contains("BLR -> DEL"))
        assertTrue(share.text.contains("18 Dec, 06:15 IST"))

        assertEquals("IRCTC · PNR 2451829301 · 18 Dec, 06:15", ActionPlanner.formatCompactHeader(ticket))
    }

    @Test
    fun nullOrBlankPnrAndReferenceIdSafelyOmitCopyText() {
        val blankTicket = ParsedResult.Ticket(
            provider = "IndiGo",
            pnr = "   ",
            departureEpochMs = sampleEpochMs,
            origin = "BOM",
            destination = "DEL",
            tier = Tier.CLOUD,
            confidence = 0.85f,
            latencyMs = 60L
        )
        val ticketActions = ActionPlanner.plan(blankTicket)
        assertTrue(ticketActions.none { it is ActionCommand.CopyText })
        assertTrue(ticketActions.any { it is ActionCommand.ShareSummary })

        val billNoRef = ParsedResult.Bill(
            biller = "Airtel",
            amountInr = 999.0,
            dueDateIso = "2026-12-22",
            referenceId = null,
            tier = Tier.CLOUD,
            confidence = 0.9f,
            latencyMs = 70L
        )
        val billActions = ActionPlanner.plan(billNoRef)
        val copies = billActions.filterIsInstance<ActionCommand.CopyText>()
        assertEquals(1, copies.size)
        assertEquals("Copy Amount", copies.single().label)
        assertEquals("999", copies.single().value)

        val billEmptyAll = ParsedResult.Bill(
            biller = "Vendor",
            amountInr = null,
            dueDateIso = null,
            referenceId = "",
            tier = Tier.CLOUD,
            confidence = 0.75f,
            latencyMs = 70L
        )
        val emptyBillActions = ActionPlanner.plan(billEmptyAll)
        assertTrue(emptyBillActions.none { it is ActionCommand.CopyText })
        assertEquals(1, emptyBillActions.size)
        assertTrue(emptyBillActions.single() is ActionCommand.ShareSummary)
    }

    @Test
    fun billWithAmountAndRefEmitsBothCopyCommandsAndShareSummary() {
        val bill = ParsedResult.Bill(
            biller = "BESCOM",
            amountInr = 1450.50,
            dueDateIso = "2026-12-20",
            referenceId = "ACC-778899",
            tier = Tier.ON_DEVICE,
            confidence = 0.91f,
            latencyMs = 95L
        )
        val actions = ActionPlanner.plan(bill)
        assertEquals(3, actions.size)

        val copies = actions.filterIsInstance<ActionCommand.CopyText>()
        assertEquals(2, copies.size)
        assertEquals("Copy Amount" to "1450.50", copies[0].label to copies[0].value)
        assertEquals("Copy Ref" to "ACC-778899", copies[1].label to copies[1].value)

        val share = actions.filterIsInstance<ActionCommand.ShareSummary>().single()
        assertEquals("BESCOM · INR 1450.50 · Due 2026-12-20 · Ref ACC-778899", share.text)
        assertEquals("BESCOM · ₹1450.50 · Due 2026-12-20", ActionPlanner.formatCompactHeader(bill))
    }

    @Test
    fun ticketAlarmUsesMinusTwoHoursAndHandlesMidnightWrap() {
        val midnightDeparture = LocalDateTime.of(2026, 12, 18, 0, 30)
            .atZone(istZone).toInstant().toEpochMilli()
        val ticket = ParsedResult.Ticket(
            provider = "IndiGo",
            pnr = "ABC123",
            departureEpochMs = midnightDeparture,
            origin = "BLR",
            destination = "DEL",
            tier = Tier.ON_DEVICE,
            confidence = 0.92f,
            latencyMs = 80L
        )

        val actions = ActionPlanner.plan(ticket, nowMs = fixedNowMs)
        assertEquals(3, actions.size)
        val alarm = actions.filterIsInstance<ActionCommand.SetAlarm>().single()
        // 00:30 minus 2 hours -> 22:30 previous day
        assertEquals(22, alarm.hour)
        assertEquals(30, alarm.minute)
        assertTrue(alarm.message.contains("IndiGo"))
    }

    @Test
    fun eventAlarmUsesMinusFifteenMinutesWithinThreeCommands() {
        val eventStart = LocalDateTime.of(2026, 12, 18, 16, 0)
            .atZone(istZone).toInstant().toEpochMilli()
        val event = ParsedResult.Event(
            title = "Design sync",
            startEpochMs = eventStart,
            endEpochMs = eventStart + 3_600_000L,
            location = "Google Meet",
            tier = Tier.CLOUD,
            confidence = 0.94f,
            latencyMs = 50L
        )

        val actions = ActionPlanner.plan(event, nowMs = fixedNowMs)
        assertEquals(3, actions.size)
        val alarm = actions.filterIsInstance<ActionCommand.SetAlarm>().single()
        assertEquals(15, alarm.hour)
        assertEquals(45, alarm.minute)
        assertEquals("Design sync", alarm.message)
    }

    @Test
    fun pastTimeAlarmIsOmitted() {
        val soonEventStart = fixedNowMs + 10 * 60_000L // only 10m from now -> -15m is in the past
        val event = ParsedResult.Event(
            title = "Quick call",
            startEpochMs = soonEventStart,
            endEpochMs = soonEventStart + 1_800_000L,
            location = null,
            tier = Tier.CLOUD,
            confidence = 0.9f,
            latencyMs = 40L
        )
        val eventActions = ActionPlanner.plan(event, nowMs = fixedNowMs)
        assertTrue(eventActions.none { it is ActionCommand.SetAlarm })

        val soonTicketDep = fixedNowMs + 60 * 60_000L // 1h from now -> -2h is in the past
        val ticket = ParsedResult.Ticket(
            provider = "IRCTC",
            pnr = "9988776655",
            departureEpochMs = soonTicketDep,
            origin = "BOM",
            destination = "PNQ",
            tier = Tier.ON_DEVICE,
            confidence = 0.9f,
            latencyMs = 90L
        )
        val ticketActions = ActionPlanner.plan(ticket, nowMs = fixedNowMs)
        assertTrue(ticketActions.none { it is ActionCommand.SetAlarm })
    }

    @Test
    fun openMapsEmittedOnlyForNonBlankEventLocationAndPreservesSpecialChars() {
        val eventNullLoc = ParsedResult.Event(
            title = "Team Sync",
            startEpochMs = sampleEpochMs,
            endEpochMs = sampleEpochMs + 3_600_000L,
            location = null,
            tier = Tier.CLOUD,
            confidence = 0.9f,
            latencyMs = 40L
        )
        assertTrue(ActionPlanner.plan(eventNullLoc, nowMs = fixedNowMs).none { it is ActionCommand.OpenMaps })

        val eventBlankLoc = eventNullLoc.copy(location = "   \t ")
        assertTrue(ActionPlanner.plan(eventBlankLoc, nowMs = fixedNowMs).none { it is ActionCommand.OpenMaps })

        val eventValidLoc = eventNullLoc.copy(location = "  Third Wave Coffee, 12th Main & 100ft Rd #42  ")
        val actions = ActionPlanner.plan(eventValidLoc, nowMs = fixedNowMs)
        assertTrue(actions.size <= 3)
        val maps = actions.filterIsInstance<ActionCommand.OpenMaps>().single()
        assertEquals("Third Wave Coffee, 12th Main & 100ft Rd #42", maps.query)
        assertEquals("Open Maps", maps.label)
    }
}
