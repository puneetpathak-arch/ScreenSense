package com.screensense.gatekeeper

/**
 * Deterministic L3 gate: drops casual chatter before any LLM inference.
 * Design rule (RULES.md §6.2): gate misses are unrecoverable false negatives,
 * so validate every regex change for BOTH filter rate and recall.
 */
object RegexGate {
    // Explicit clock times or numeric calendar dates
    private val STRONG_TIME_OR_DATE = Regex(
        """(?i)\b\d{1,2}(?::\d{2})?\s*(?:am|pm|baje|bje)\b|\b\d{1,2}:\d{2}\b|\b\d{1,2}/\d{1,2}(?:/\d{2,4})?\b|\b\d{1,2}-\d{1,2}-\d{2,4}\b|\b\d{1,2}(?:st|nd|rd|th)?\s+(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)\b|बजे"""
    )

    // Currency amounts, bills, UPI, invoices, tax IDs
    private val STRONG_CURRENCY_BILL = Regex(
        """(?i)(₹|\binr\s+\d+|\brs\.?\s*\d+|\b\d+(?:\.\d+)?\s*(?:rs\.?|rupees?|rupaye|rupaya)\b|\b(amount|bill|invoice|gst|gstin|emi|rent|electricity|broadband|upi|gpay|phonepe|paytm|overdue|challan|premium|fees?|refund|salary|ifsc|pan|a/c|acct)\b|बिल|पेमेंट|रुपये|किराया|बकाया)"""
    )

    // Clear travel / ticket / PNR cues
    private val STRONG_TICKET_TRAVEL = Regex(
        """(?i)(\b(pnr|irctc|indigo|air\s*india|vistara|spicejet|akasa|makemytrip|redbus|boarding|berth|platform|terminal|itinerary|waitlist|rac)\b|\b(?:train|flight|bus|movie|cab)\s+(?:ticket|booking|confirmed|pnr|seat|pick\s*up|pickup|book)\b|\bticket\b|टिकट|ट्रेन|फ्लाइट|बुकिंग|पीएनआर)"""
    )

    // Explicit formal appointments, work events, deadlines, or deliveries
    private val STRONG_EVENT_TASK = Regex(
        """(?i)(\b(meeting|sync|standup|interview|appointment|dentist|clinic|webinar|workshop|viva|deadline|submit|submission|renew|renewal|courier|delivery|dispatched|shipped|reminder|todo|follow\s*up)\b|मीटिंग|सबमिट|डेडलाइन|डॉक्टर|अपॉइंटमेंट|रिन्यू)"""
    )

    // Weak day/part-of-day cues (insufficient alone; must pair with an actionable cue)
    private val RELATIVE_DAY_OR_WEEKDAY = Regex(
        """(?i)(\b(today|tomorrow|aaj|kal|parso|tonight|morning|afternoon|evening|night|subah|dopahar|shaam|raat|monday|mon|tuesday|tues|tue|wednesday|wed|thursday|thurs|thur|thu|friday|fri|saturday|sat|sunday|sun)\b|आज|कल|परसों|सुबह|दोपहर|शाम|रात)"""
    )

    // Weak commitment/social verbs & nouns (must pair with a date/day cue)
    private val ACTION_OR_EVENT_CUE = Regex(
        """(?i)(\b(call|demo|session|class|exam|reschedule|postpone|prepone|cancel|confirm|confirmed|milte|milna|bhej|bhejna|send|share|attach|upload|book|booked|bring|pick\s*up|pickup|drop|visit|party|dinner|lunch|coffee|wedding|shaadi|function|event|slot|rsvp|task|return|verify|review|pay|due|shift|transfer|paid|recharge|wifi|le\s+aana|check)\b|मिलते|मिलना|भेज|भेजना|बुक|इवेंट|डिनर|लंच|जमा)"""
    )

    private val CASUAL_CHAT_EXCLUSION = Regex(
        """(?i)(\b(dekhi\s+kya|dekha\s+kya|kya\s+haal|kaise\s+ho|kaisa\s+tha|did\s+you\s+(?:see|watch|like|hear)|how\s+was|what\s+happened|happy\s+birthday|good\s+morning|good\s+night|good\s+evening|just\s+(?:woke|finished)|feeling\s+sleepy|ghar\s+pahunch|love\s+this)\b)"""
    )

    private val NOISE_ONLY_REGEX = Regex(
        """(?i)^(ok+|okay|k|kk|hm+|hmm+|ha+|haan|haa|yes|no|nope|yup|yep|yeah|nah|thanks|thank you|thx|ty|wc|welcome|welcome!|gn|gm|good morning|good night|good afternoon|bye|tc|take care|lol|lmao|haha+|hehe+|nice|cool|great|awesome|done|sure|fine|np|no problem|sorry|my bad|true|same|acha|accha|theek|thik|theek hai|thik hai|sahi|mast|badiya|badhiya|shukriya|dhanyawad|bhai|bro|dude|yaar|hi|hello|hey|sup|what's up|kya haal|kaise ho|all good|see ya|brb|omw|👍+|❤️+|😂+|🙏+|👌+|🔥+|✅+|😊+|💯+)[.!?\s]*$"""
    )

    fun passes(normalizedText: String): Boolean {
        val trimmed = normalizedText.trim()
        if (trimmed.length < 3) return false
        if (NOISE_ONLY_REGEX.matches(trimmed)) return false

        val hasStrong = STRONG_TIME_OR_DATE.containsMatchIn(trimmed) ||
            STRONG_CURRENCY_BILL.containsMatchIn(trimmed) ||
            STRONG_TICKET_TRAVEL.containsMatchIn(trimmed) ||
            STRONG_EVENT_TASK.containsMatchIn(trimmed)

        if (hasStrong) {
            return true
        }

        if (CASUAL_CHAT_EXCLUSION.containsMatchIn(trimmed)) {
            return false
        }

        return RELATIVE_DAY_OR_WEEKDAY.containsMatchIn(trimmed) &&
            ACTION_OR_EVENT_CUE.containsMatchIn(trimmed)
    }

    /**
     * Used before offering cloud fallback on notification failures so weak borderline
     * messages aren't surfaced with a noisy "Couldn't read that" floating pill.
     */
    fun hasStrongActionableSignal(normalizedText: String): Boolean =
        STRONG_TIME_OR_DATE.containsMatchIn(normalizedText) ||
            STRONG_CURRENCY_BILL.containsMatchIn(normalizedText) ||
            STRONG_TICKET_TRAVEL.containsMatchIn(normalizedText)
}
