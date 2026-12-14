package com.screensense.gatekeeper

/**
 * Deterministic L3 gate: drops casual chatter before any LLM inference.
 * Design rule (RULES.md §6.2): gate misses are unrecoverable false negatives,
 * so validate every regex change for BOTH filter rate and recall.
 */
object RegexGate {
    private val DATE_TIME_CUES = Regex(
        """(?i)\b(today|tomorrow|aaj|kal|parso|tonight|morning|afternoon|evening|night|subah|dopahar|shaam|raat|baje|am|pm|monday|mon|tuesday|tues|tue|wednesday|wed|thursday|thurs|thur|thu|friday|fri|saturday|sat|sunday|sun|jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)\b|\b\d{1,2}:\d{2}\b|\b\d{1,2}/\d{1,2}(?:/\d{2,4})?\b|\b\d{1,2}-\d{1,2}-\d{2,4}\b|(आज|कल|परसों|सुबह|दोपहर|शाम|रात|बजे)"""
    )

    private val CURRENCY_BILL_CUES = Regex(
        """(?i)(₹|\binr\b|\brs\.?\b|\brupees?\b|\brupaye\b|\brupaya\b|\bamount\b|\bdue\b|\bbill\b|\binvoice\b|\bgst\b|\bgstin\b|\bemi\b|\brent\b|\brecharge\b|\belectricity\b|\bbroadband\b|\bwifi\b|\bpay\b|\bpayment\b|\btransfer\b|\bupi\b|\bgpay\b|\bphonepe\b|\bpaytm\b|\bpaid\b|\breceived\b|\brefund\b|\bbalance\b|\boverdue\b|\breminder\b|\bfees\b|\bfee\b|\bpremium\b|\bchallan\b|बिल|पेमेंट|रुपये|किराया|बकाया|जमा)"""
    )

    private val TICKET_TRAVEL_CUES = Regex(
        """(?i)\b(pnr|irctc|train|flight|boarding|gate|seat|berth|coach|platform|indigo|air\s*india|vistara|spicejet|akasa|makemytrip|redbus|bus|cab|uber|ola|ticket|booking|confirmed|waitlist|wl|rac|departure|arrival|itinerary|terminal)\b|(टिकट|ट्रेन|फ्लाइट|बुकिंग|सीट|पीएनआर)"""
    )

    private val COMMITMENT_TASK_CUES = Regex(
        """(?i)\b(meeting|sync|call|standup|demo|interview|appointment|doctor|dentist|clinic|session|class|exam|viva|deadline|submit|submission|review|shift|reschedule|postpone|prepone|cancel|confirm|confirmed|milte|milna|bhej|bhejna|send|share|attach|upload|book|bring|pick\s*up|pickup|drop|renew|renewal|schedule|scheduled|visit|party|dinner|lunch|coffee|wedding|function|event|webinar|workshop|slot|rsvp|follow\s*up|todo|task)\b|(मीटिंग|कॉल|मिलते|मिलना|भेज|भेजना|सबमिट|डेडलाइन|डॉकटर|डॉक्टर|अपॉइंटमेंट|बुक|रिन्यू|इवेंट|डिनर|लंच)"""
    )

    private val STRUCTURED_DOC_CUES = Regex(
        """(?i)\b(order|tracking|delivery|courier|dispatched|shipped|policy|receipt|statement|folio|reference|ref|voucher|claim|pan|ifsc|a/c|acct|account)\b"""
    )

    private val NOISE_ONLY_REGEX = Regex(
        """(?i)^(ok+|okay|k|kk|hm+|hmm+|ha+|haan|haa|yes|no|nope|yup|yep|yeah|nah|thanks|thank you|thx|ty|wc|welcome|welcome!|gn|gm|good morning|good night|good afternoon|bye|tc|take care|lol|lmao|haha+|hehe+|nice|cool|great|awesome|done|sure|fine|np|no problem|sorry|my bad|true|same|acha|accha|theek|thik|theek hai|thik hai|sahi|mast|badiya|badhiya|shukriya|dhanyawad|bhai|bro|dude|yaar|hi|hello|hey|sup|what's up|kya haal|kaise ho|all good|see ya|brb|omw|👍+|❤️+|😂+|🙏+|👌+|🔥+|✅+|😊+|💯+)[.!?\s]*$"""
    )

    fun passes(normalizedText: String): Boolean {
        val trimmed = normalizedText.trim()
        if (trimmed.length < 3) return false
        if (NOISE_ONLY_REGEX.matches(trimmed)) return false

        return DATE_TIME_CUES.containsMatchIn(trimmed) ||
            CURRENCY_BILL_CUES.containsMatchIn(trimmed) ||
            TICKET_TRAVEL_CUES.containsMatchIn(trimmed) ||
            COMMITMENT_TASK_CUES.containsMatchIn(trimmed) ||
            STRUCTURED_DOC_CUES.containsMatchIn(trimmed)
    }
}
