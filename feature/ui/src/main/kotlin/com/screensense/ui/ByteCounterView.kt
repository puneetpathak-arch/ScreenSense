package com.screensense.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

/**
 * Displays exact outbound bytes tracked by `NetworkByteTracker`.
 * In Airplane Mode / On-device execution this displays `0 B`.
 */
@Composable
fun ByteCounterView(
    bytesSent: Long,
    modifier: Modifier = Modifier
) {
    val formatted = when {
        bytesSent < 1024L -> "$bytesSent B"
        bytesSent < 1024L * 1024L -> "%.1f KB".format(bytesSent / 1024.0)
        else -> "%.2f MB".format(bytesSent / (1024.0 * 1024.0))
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Row(modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)) {
            Text(
                text = "Network: $formatted",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
