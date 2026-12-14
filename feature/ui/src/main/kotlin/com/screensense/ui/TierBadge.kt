package com.screensense.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.screensense.domain.model.Tier

/**
 * Plain-language processing badge (RULES.md §4.3):
 * - `ON_DEVICE` -> "Runs on your phone"
 * - `CLOUD` -> "Uses cloud (sensitive details hidden)"
 */
@Composable
fun TierBadge(
    tier: Tier,
    modifier: Modifier = Modifier
) {
    val label = when (tier) {
        Tier.ON_DEVICE -> "Runs on your phone"
        Tier.CLOUD -> "Uses cloud (sensitive details hidden)"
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
        shape = PillShape,
        color = containerColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            StatusDot(color = contentColor)
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = contentColor
            )
        }
    }
}
