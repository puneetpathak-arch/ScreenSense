package com.screensense.capture

import android.app.Notification
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.screensense.domain.model.CaptureSource
import com.screensense.domain.model.RawSignal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * L2 NotificationListenerService.
 *
 * Strict architecture rules (RULES.md §3):
 * - NEVER calls LLMs, hits the network, or references Compose UI.
 * - NEVER blocks `onNotificationPosted()`.
 * - Parses `MessagingStyle` (`EXTRA_MESSAGES`) before falling back to `EXTRA_BIG_TEXT` / `EXTRA_TEXT`.
 * - Drops Android 15/16 OS-redacted OTP notifications cleanly (increments counter only).
 * - Enqueues `RawSignal` into a bounded `Channel(capacity = 32, DROP_OLDEST)`.
 */
class ScreenSenseNotificationListener : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val signalChannel = Channel<RawSignal>(
        capacity = 32,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    val signals: Flow<RawSignal> = signalChannel.receiveAsFlow()
    val droppedOtpCount = AtomicLong(0L)

    /**
     * Injected by `:app` wiring via listener/callback so `L2` never imports `L4` or `L1`.
     */
    @Volatile
    var allowlistProvider: () -> Set<String> = { emptySet() }

    @Volatile
    var isPausedProvider: () -> Boolean = { false }

    @Volatile
    var onSignalAccepted: ((RawSignal) -> Unit)? = null

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (isPausedProvider()) return

        val pkg = sbn.packageName ?: return
        if (!NotificationCapturePolicy.isPackageAllowed(pkg, allowlistProvider())) return

        val notification = sbn.notification ?: return
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        val extras = notification.extras ?: return

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val rawText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val hasSensitiveFlag = if (Build.VERSION.SDK_INT >= 35) {
            (notification.flags and FLAG_SENSITIVE_CONTENT) != 0
        } else {
            false
        }

        if (NotificationCapturePolicy.isOtpRedactedNotification(title, rawText, hasSensitiveFlag)) {
            droppedOtpCount.incrementAndGet()
            return
        }

        val extracted = extractMessagingStyleOrFallback(extras, sbn.postTime) ?: return

        val signal = RawSignal(
            id = "${sbn.key}:${extracted.timestampMs}:${UUID.randomUUID().toString().take(8)}",
            sourcePackage = pkg,
            senderLabel = extracted.senderLabel,
            text = extracted.text,
            messageTimestampMs = extracted.timestampMs,
            captureSource = CaptureSource.NOTIFICATION
        )

        // Non-blocking enqueue (DROP_OLDEST)
        val result = signalChannel.trySend(signal)
        if (result.isSuccess) {
            onSignalAccepted?.invoke(signal)
        }
    }

    override fun onCreate() {
        super.onCreate()
        onServiceAttached?.invoke(this)
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        onServiceAttached?.invoke(this)
    }

    override fun onDestroy() {
        signalChannel.close()
        serviceScope.cancel()
        super.onDestroy()
    }

    private data class ExtractedMessage(
        val senderLabel: String,
        val text: String,
        val timestampMs: Long
    )

    @Suppress("DEPRECATION")
    private fun extractMessagingStyleOrFallback(extras: Bundle, fallbackTimeMs: Long): ExtractedMessage? {
        // 1. Prefer Notification.MessagingStyle (EXTRA_MESSAGES) so grouped chats aren't collapsed
        val messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        if (!messages.isNullOrEmpty()) {
            val latest = messages.lastOrNull() as? Bundle
            if (latest != null) {
                val msgText = latest.getCharSequence("text")?.toString()?.trim()
                val sender = latest.getCharSequence("sender")?.toString()?.trim()
                    ?: extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim()
                    ?: "Unknown"
                val timeMs = latest.getLong("time", fallbackTimeMs).takeIf { it > 0L } ?: fallbackTimeMs
                if (!msgText.isNullOrEmpty()) {
                    return ExtractedMessage(senderLabel = sender, text = msgText, timestampMs = timeMs)
                }
            }
        }

        // 2. Fallback to EXTRA_BIG_TEXT / EXTRA_TEXT
        val fallbackText = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim()
            ?: return null

        if (fallbackText.isEmpty()) return null
        val fallbackSender = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim() ?: "Unknown"
        return ExtractedMessage(senderLabel = fallbackSender, text = fallbackText, timestampMs = fallbackTimeMs)
    }

    companion object {
        // Mirrors Android 15+ hidden/public sensitive notification bit where present
        private const val FLAG_SENSITIVE_CONTENT = 0x00000080

        /**
         * Set by `:app` `Application.onCreate()` so `L2` never imports `L1`/`L4`/`L6`.
         */
        @Volatile
        var onServiceAttached: ((ScreenSenseNotificationListener) -> Unit)? = null
    }
}
