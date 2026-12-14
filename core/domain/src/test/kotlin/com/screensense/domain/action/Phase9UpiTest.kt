package com.screensense.domain.action

import com.screensense.domain.model.CaptureSource
import com.screensense.domain.model.ParsedResult
import com.screensense.domain.model.RawSignal
import com.screensense.domain.model.Tier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase9UpiTest {

    @Test
    fun vpaRegexValidatesStrictFormatAndRejectsMalformed() {
        assertTrue(SafetyPolicy.isValidVpa("rahul.sharma_99-a@okicici"))
        assertTrue(SafetyPolicy.isValidVpa("ab@ybl"))
        assertTrue(SafetyPolicy.isValidVpa("  amit99@okhdfcbank  "))

        assertFalse(SafetyPolicy.isValidVpa(null))
        assertFalse(SafetyPolicy.isValidVpa(""))
        assertFalse(SafetyPolicy.isValidVpa("a@ybl"))
        assertFalse(SafetyPolicy.isValidVpa("@okicici"))
        assertFalse(SafetyPolicy.isValidVpa("rahul@123"))
        assertFalse(SafetyPolicy.isValidVpa("rahul@a"))
        assertFalse(SafetyPolicy.isValidVpa("rahul@okicici.com"))
        assertFalse(SafetyPolicy.isValidVpa("rahul sh@ybl"))
    }

    @Test
    fun indianPhoneNormalizationStripsPrefixesAndRejectsInvalid() {
        assertEquals("9876543210", SafetyPolicy.normalizeIndianPhone("+91 98765-43210"))
        assertEquals("9876543210", SafetyPolicy.normalizeIndianPhone("09876543210"))
        assertEquals("9876543210", SafetyPolicy.normalizeIndianPhone("919876543210"))
        assertEquals("6123456789", SafetyPolicy.normalizeIndianPhone("(612) 345-6789"))

        assertNull(SafetyPolicy.normalizeIndianPhone(null))
        assertNull(SafetyPolicy.normalizeIndianPhone(""))
        assertNull(SafetyPolicy.normalizeIndianPhone("98765")) // short
        assertNull(SafetyPolicy.normalizeIndianPhone("98765abc10")) // letters
        assertNull(SafetyPolicy.normalizeIndianPhone("5123456789")) // does not start with 6-9
        assertNull(SafetyPolicy.normalizeIndianPhone("+1 9876543210")) // non-Indian country code

        assertEquals("******3210", SafetyPolicy.maskPhoneNumber("+91 98765-43210"))
    }

    @Test
    fun trustedUpiContactRequiresAtLeastVpaOrPhoneNumber() {
        val rejected = runCatching {
            TrustedUpiContact(
                sourcePackage = "com.whatsapp",
                senderLabel = "Rahul",
                displayName = "Rahul",
                phoneNumber = null,
                vpa = null
            )
        }.isFailure
        assertTrue(rejected)
    }

    @Test
    fun unknownSenderWithExplicitVpaIsBlockedAndOmitsOpenUpiDraft() {
        val signal = RawSignal(
            id = "u1",
            sourcePackage = "com.whatsapp",
            senderLabel = "Unknown",
            text = "Pay Rs 400 to stranger@ybl",
            messageTimestampMs = 1765890000000L,
            captureSource = CaptureSource.NOTIFICATION
        )
        val bill = ParsedResult.Bill(
            biller = "stranger@ybl",
            amountInr = 400.0,
            dueDateIso = null,
            referenceId = "INV-1",
            tier = Tier.ON_DEVICE,
            confidence = 0.90f,
            latencyMs = 20L
        )
        val proposal = SafetyPolicy.buildProposal(
            signal = signal,
            sourceAppLabel = "WhatsApp",
            result = bill,
            rawContainedPaymentRecipient = true
        )
        assertTrue(proposal.paymentRecipientBlocked)
        assertNull((proposal.result as ParsedResult.Bill).biller)

        val actions = ActionPlanner.plan(
            result = proposal.result,
            upiContext = UpiPlanContext(
                sourcePackage = signal.sourcePackage,
                senderLabel = signal.senderLabel,
                explicitVpa = "stranger@ybl",
                isSenderBlocked = proposal.paymentRecipientBlocked
            )
        )
        assertTrue(actions.size <= 3)
        assertFalse(actions.any { it is ActionCommand.OpenUpiDraft })
    }

    @Test
    fun pinnedContactAllowsBothVpaAndPhoneOnlyWithoutGuessingHandles() {
        val vpaPinned = TrustedUpiContact(
            sourcePackage = "com.whatsapp",
            senderLabel = "Rahul Sharma",
            displayName = "Rahul S",
            phoneNumber = "9876543210",
            vpa = "rahul@okicici"
        )
        val bill = ParsedResult.Bill(
            biller = null,
            amountInr = 450.0,
            dueDateIso = null,
            referenceId = "Dinner split",
            tier = Tier.ON_DEVICE,
            confidence = 0.92f,
            latencyMs = 25L
        )
        val vpaActions = ActionPlanner.plan(
            result = bill,
            upiContext = UpiPlanContext(
                sourcePackage = "com.whatsapp",
                senderLabel = "Rahul Sharma",
                pinnedContact = vpaPinned
            )
        )
        val vpaDraft = vpaActions.filterIsInstance<ActionCommand.OpenUpiDraft>().single()
        assertEquals("rahul@okicici", vpaDraft.vpa)
        assertEquals("9876543210", vpaDraft.phoneNumber)
        assertEquals("Rahul S", vpaDraft.payeeName)
        assertFalse(vpaDraft.requiresExtraConfirm)

        // Phone-only pinned contact: vpa MUST stay null (never guess @ybl/@okaxis/@upi)
        val phonePinned = TrustedUpiContact(
            sourcePackage = "com.whatsapp",
            senderLabel = "Mom",
            displayName = "Mom",
            phoneNumber = "+91 98765-43210",
            vpa = null
        )
        val phoneActions = ActionPlanner.plan(
            result = bill.copy(amountInr = 650.0),
            upiContext = UpiPlanContext(
                sourcePackage = "com.whatsapp",
                senderLabel = "Mom",
                pinnedContact = phonePinned
            )
        )
        val phoneDraft = phoneActions.filterIsInstance<ActionCommand.OpenUpiDraft>().single()
        assertNull(phoneDraft.vpa)
        assertEquals("9876543210", phoneDraft.phoneNumber)
        assertTrue(phoneDraft.requiresExtraConfirm)

        // Ensure UpiUriBuilder refuses to construct a guessed upi://pay link without VPA
        val threw = runCatching { UpiUriBuilder.buildPayUri(phoneDraft) }.isFailure
        assertTrue(threw)

        // Fuzzy mismatch ("Rahul" != "Rahul Sharma") must NOT match pinned contact
        val fuzzyActions = ActionPlanner.plan(
            result = bill,
            upiContext = UpiPlanContext(
                sourcePackage = "com.whatsapp",
                senderLabel = "Rahul",
                pinnedContact = vpaPinned
            )
        )
        assertFalse(fuzzyActions.any { it is ActionCommand.OpenUpiDraft })
    }

    @Test
    fun scamAndUrgencyCuesFlagWarningBadgeAndRequireExtraConfirm() {
        listOf(
            "URGENT: pay Rs 300 to help@ybl",
            "Transfer Rs 250 immediately to verify@okaxis",
            "Your account blocked! Pay Rs 400 to kyc@ibl"
        ).forEach { msg ->
            val signal = RawSignal(
                id = "s-${msg.hashCode()}",
                sourcePackage = "com.whatsapp",
                senderLabel = "Amit",
                text = msg,
                messageTimestampMs = 1765890000000L,
                captureSource = CaptureSource.NOTIFICATION
            )
            val bill = ParsedResult.Bill(
                biller = "Amit",
                amountInr = 300.0,
                dueDateIso = null,
                referenceId = "REQ-1",
                tier = Tier.CLOUD,
                confidence = 0.95f,
                latencyMs = 30L
            )
            val proposal = SafetyPolicy.buildProposal(
                signal = signal,
                sourceAppLabel = "WhatsApp",
                result = bill,
                rawContainedPaymentRecipient = true
            )
            assertTrue("Expected scamWarningFlagged for '$msg'", proposal.scamWarningFlagged)
            assertTrue(proposal.needsConfirmation)

            val actions = ActionPlanner.plan(
                result = proposal.result,
                upiContext = UpiPlanContext(
                    sourcePackage = signal.sourcePackage,
                    senderLabel = signal.senderLabel,
                    explicitVpa = "amit@okicici",
                    scamCueFlagged = proposal.scamWarningFlagged
                )
            )
            val upi = actions.filterIsInstance<ActionCommand.OpenUpiDraft>().single()
            assertTrue(upi.requiresExtraConfirm)
        }
    }

    @Test
    fun extraConfirmBoundary500Point00Vs500Point01() {
        val baseBill = ParsedResult.Bill(
            biller = "Landlord",
            amountInr = 500.00,
            dueDateIso = null,
            referenceId = "Rent",
            tier = Tier.ON_DEVICE,
            confidence = 0.95f,
            latencyMs = 10L
        )
        val ctx = UpiPlanContext(
            sourcePackage = "com.whatsapp",
            senderLabel = "Landlord",
            explicitVpa = "landlord@okicici"
        )

        val at500 = ActionPlanner.plan(baseBill.copy(amountInr = 500.00), upiContext = ctx)
            .filterIsInstance<ActionCommand.OpenUpiDraft>().single()
        assertFalse(at500.requiresExtraConfirm)

        val at500Point01 = ActionPlanner.plan(baseBill.copy(amountInr = 500.01), upiContext = ctx)
            .filterIsInstance<ActionCommand.OpenUpiDraft>().single()
        assertTrue(at500Point01.requiresExtraConfirm)
    }

    @Test
    fun upiUriBuilderEncodesSpacesAndSpecialCharsSafely() {
        val cmd = ActionCommand.OpenUpiDraft(
            vpa = "rahul.sharma@okicici",
            payeeName = "Rahul Sharma & Co",
            amountInr = 500.01,
            note = "Rent & WiFi / Oct 2026",
            requiresExtraConfirm = true
        )
        val uri = UpiUriBuilder.buildPayUri(cmd)
        assertEquals(
            "upi://pay?pa=rahul.sharma%40okicici&pn=Rahul%20Sharma%20%26%20Co&am=500.01&cu=INR&tn=Rent%20%26%20WiFi%20%2F%20Oct%202026",
            uri
        )
    }
}
