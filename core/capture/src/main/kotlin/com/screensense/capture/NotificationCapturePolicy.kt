package com.screensense.capture

/**
 * Pure-Kotlin helper functions used by ScreenSenseNotificationListener.
 * Separated so L2 policy logic (allowlist, banking exclusions, OTP-redaction skip)
 * can be verified cleanly on JVM.
 */
object NotificationCapturePolicy {
    /**
     * Banking, UPI, and payment apps excluded by default (RULES.md §4.6).
     */
    val DEFAULT_EXCLUDED_PACKAGES: Set<String> = setOf(
        "com.google.android.apps.nbu.paisa.user", // Google Pay
        "com.phonepe.app",
        "net.one97.paytm",
        "in.org.npci.upiapp",                     // BHIM
        "com.csam.icici.bank.imobile",
        "com.snapwork.hdfc",
        "com.sbi.lotusintouch",
        "com.axis.mobile",
        "com.msf.kbank.mobile",
        "com.cred.app"
    )

    private val OS_OTP_REDACTED_MARKERS = listOf(
        "sensitive notification content hidden",
        "content hidden",
        "verification code hidden",
        "otp hidden"
    )

    private val OTP_PATTERN = Regex("""(?i)\b(otp|one[\s-]?time\s+password|verification\s+code)\b""")

    fun isPackageAllowed(packageName: String, allowlist: Set<String>): Boolean {
        if (packageName in DEFAULT_EXCLUDED_PACKAGES) return false
        return packageName in allowlist
    }

    /**
     * Detects Android 15/16 OS-redacted OTP notifications and drops them cleanly.
     * RULES.md §4.6: Never attempt to bypass or reconstruct OS-redacted content.
     */
    fun isOtpRedactedNotification(title: String?, text: String?, hasSensitiveFlag: Boolean): Boolean {
        if (hasSensitiveFlag) return true
        val combined = "${title.orEmpty()} ${text.orEmpty()}".lowercase().trim()
        if (OS_OTP_REDACTED_MARKERS.any { combined.contains(it) }) return true
        // Also drop explicit OTP messages without actionable scheduling context
        if (combined.contains("sensitive") && OTP_PATTERN.containsMatchIn(combined)) return true
        return false
    }
}
