package com.screensense.app.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.screensense.app.ScreenSenseApp
import com.screensense.domain.model.CaptureSource
import com.screensense.domain.model.RawSignal
import java.util.UUID

/**
 * Phase 3 Debug-only notification replay harness (`src/debug/`).
 * Never compiled into release builds.
 *
 * Usage via adb:
 * ```
 * adb shell am broadcast \
 *   -n com.screensense.app/com.screensense.app.debug.DebugReplayReceiver \
 *   -a com.screensense.app.DEBUG_REPLAY \
 *   --es pkg "com.whatsapp" \
 *   --es sender "Amit" \
 *   --es text "kal shaam 4 baje design sync"
 * ```
 */
class DebugReplayReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_DEBUG_REPLAY) return
        val text = intent.getStringExtra(EXTRA_TEXT) ?: return
        val pkg = intent.getStringExtra(EXTRA_PACKAGE) ?: "com.whatsapp"
        val sender = intent.getStringExtra(EXTRA_SENDER) ?: "DebugSender"
        val ts = intent.getLongExtra(EXTRA_TIMESTAMP_MS, System.currentTimeMillis())

        val signal = RawSignal(
            id = "replay:${ts}:${UUID.randomUUID().toString().take(8)}",
            sourcePackage = pkg,
            senderLabel = sender,
            text = text,
            messageTimestampMs = ts,
            captureSource = CaptureSource.NOTIFICATION
        )

        Log.i(TAG, "Replaying debug signal id=${signal.id} pkg=$pkg sender=$sender")
        val app = context.applicationContext as? ScreenSenseApp ?: return
        app.replaySignalForDebug(signal)
    }

    companion object {
        private const val TAG = "DebugReplayReceiver"
        const val ACTION_DEBUG_REPLAY = "com.screensense.app.DEBUG_REPLAY"
        const val EXTRA_PACKAGE = "pkg"
        const val EXTRA_SENDER = "sender"
        const val EXTRA_TEXT = "text"
        const val EXTRA_TIMESTAMP_MS = "ts"
    }
}
