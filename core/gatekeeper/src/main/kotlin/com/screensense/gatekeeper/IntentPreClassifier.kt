package com.screensense.gatekeeper

import com.screensense.domain.model.IntentHint

/**
 * Lightweight rule-based pre-classifier to guide prompt selection / schema narrowing in L4.
 */
object IntentPreClassifier {
    private val TICKET_REGEX = Regex(
        """(?i)\b(pnr|irctc|train|flight|boarding|gate|seat|berth|coach|platform|indigo|air\s*india|vistara|spicejet|akasa|redbus|ticket|departure|arrival|terminal)\b|(टिकट|ट्रेन|फ्लाइट|पीएनआर)"""
    )
    private val BILL_REGEX = Regex(
        """(?i)(₹|\binr\b|\brs\.?\b|\brupees?\b|\brupaye\b|\brupaya\b|\bbill\b|\binvoice\b|\bgst\b|\bgstin\b|\bemi\b|\bdue\s+date\b|\bdue\b|\brent\b|\brecharge\b|\belectricity\b|\bbroadband\b|\bamount\b|\bpay\b|\bpayment\b|\btransfer\b|\boverdue\b|\bpremium\b|\bchallan\b|\bfees?\b|\bupi\b|\breceipt\b|बिल|पेमेंट|किराया|बकाया)"""
    )
    private val EVENT_REGEX = Regex(
        """(?i)\b(meeting|sync|call|standup|demo|interview|appointment|doctor|dentist|clinic|session|class|exam|viva|reschedule|postpone|prepone|shift|milte|milna|dinner|lunch|coffee|wedding|function|event|webinar|workshop|slot|visit)\b|(मीटिंग|मिलते|मिलना|अपॉइंटमेंट|डिनर|लंच|इवेंट)"""
    )
    private val TASK_REGEX = Regex(
        """(?i)\b(bhej|bhejna|send|share|submit|submission|deadline|upload|attach|review|bring|pick\s*up|pickup|drop|renew|renewal|book|follow\s*up|todo|task|reminder|remind|check)\b|(भेज|भेजना|सबमिट|डेडलाइन|रिन्यू|याद)"""
    )
    private val QUESTION_REGEX = Regex("""\?\s*$|\b(what|when|where|how|why|kya|kab|kahan|kaise|kyun|who|kaun)\b""", RegexOption.IGNORE_CASE)

    fun classify(normalizedText: String): IntentHint = when {
        TICKET_REGEX.containsMatchIn(normalizedText) -> IntentHint.TICKET
        BILL_REGEX.containsMatchIn(normalizedText) -> IntentHint.BILL
        EVENT_REGEX.containsMatchIn(normalizedText) -> IntentHint.EVENT
        TASK_REGEX.containsMatchIn(normalizedText) -> IntentHint.TASK
        QUESTION_REGEX.containsMatchIn(normalizedText) -> IntentHint.QUESTION
        else -> IntentHint.OTHER
    }
}
