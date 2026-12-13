package com.screensense.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.screensense.domain.model.Tier

/**
 * Explicit processing tier badge (RULES.md §4.3):
 * - `ON_DEVICE` -> "On-device"
 * - `CLOUD` -> "Cloud (privacy-minimized)" (never "private")
 */
@Composable
fun TierBadge(
    tier: Tier,
    modifier: Modifier = Modifier
) {
    val label = when (tier) {
        Tier.ON_DEVICE -> "On-device"
        Tier.CLOUD -> "Cloud (privacy-minimized)"
    }
    val containerColor = when (tier) {
        Tier.ON_DEVICE -> MaterialTheme.colorScheme.primaryContainer
        Tier.CLOUD -> MaterialTheme.colorScheme.secondaryContainer
    }
    val contentColor = when (tier) {
        Tier.ON_DEVICE -> MaterialTheme.colorScheme.onPrimaryContainer
        Tier.CLOUD -> MaterialTheme.colorScheme.onSecondaryContainer
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = containerColor
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            color = contentColor
        )
    }
}
