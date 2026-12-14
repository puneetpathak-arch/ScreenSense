package com.screensense.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Plain-language network indicator.
 * Displays `"Nothing left your phone"` when `bytesSent == 0L`, keeping raw byte numbers
 * for expanded technical Details.
 */
@Composable
fun ByteCounterView(
    bytesSent: Long,
    modifier: Modifier = Modifier
) {
    val label = when {
        bytesSent <= 0L -> "Nothing left your phone"
        bytesSent < 1024L -> "Sent $bytesSent B"
        bytesSent < 1024L * 1024L -> "Sent %.1f KB".format(bytesSent / 1024.0)
        else -> "Sent %.2f MB".format(bytesSent / (1024.0 * 1024.0))
    }

    Surface(
        modifier = modifier,
        shape = PillShape,
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
