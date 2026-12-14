package com.screensense.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Warm Paper (Light — default palette matching ScreenSense visual system)
private val ForestEmeraldLight = Color(0xFF146C43)
private val ForestEmeraldContainerLight = Color(0xFFE6F4EC)
private val ForestEmeraldOnContainerLight = Color(0xFF146C43)
internal val ForestEmeraldBorderLight = Color(0xFFBFE3CE)

private val WarmPaperBg = Color(0xFFF7F6F2)
private val WarmPaperCard = Color(0xFFFFFFFF)
private val WarmPaperRecessed = Color(0xFFF4F2ED)
internal val WarmPaperBorder = Color(0xFFE5E2DC)
private val PrimaryInkLight = Color(0xFF141619)
private val SecondaryInkLight = Color(0xFF5C574F)

private val WarningInkLight = Color(0xFF92400E)
private val WarningBgLight = Color(0xFFFEF3C7)
private val ErrorInkLight = Color(0xFF9B2C2C)
private val ErrorBgLight = Color(0xFFFEECEB)

// Quiet Slate (Optional Dark)
private val SageDark = Color(0xFF5BB982)
private val SageContainerDark = Color(0xFF153323)
private val SageOnContainerDark = Color(0xFFBCEFD0)

private val QuietSlateBg = Color(0xFF141619)
private val QuietSlateSurface = Color(0xFF1D2024)
private val QuietSlateSurfaceVariant = Color(0xFF262A30)
private val QuietSlateBorder = Color(0xFF2C3036)
private val PrimaryInkDark = Color(0xFFEAE8E3)
private val SecondaryInkDark = Color(0xFFA19E97)

private val WarningInkDark = Color(0xFFF0B45A)
private val WarningBgDark = Color(0xFF352A14)
private val ErrorInkDark = Color(0xFFFCA5A5)
private val ErrorBgDark = Color(0xFF4A1D1D)

private val LightColors = lightColorScheme(
    primary = ForestEmeraldLight,
    onPrimary = Color.White,
    primaryContainer = ForestEmeraldContainerLight,
    onPrimaryContainer = ForestEmeraldOnContainerLight,
    secondary = SecondaryInkLight,
    onSecondary = Color.White,
    secondaryContainer = WarmPaperRecessed,
    onSecondaryContainer = PrimaryInkLight,
    tertiary = WarningInkLight,
    onTertiary = Color.White,
    tertiaryContainer = WarningBgLight,
    onTertiaryContainer = WarningInkLight,
    error = ErrorInkLight,
    onError = Color.White,
    errorContainer = ErrorBgLight,
    onErrorContainer = ErrorInkLight,
    background = WarmPaperBg,
    onBackground = PrimaryInkLight,
    surface = WarmPaperCard,
    onSurface = PrimaryInkLight,
    surfaceVariant = WarmPaperRecessed,
    onSurfaceVariant = SecondaryInkLight,
    outlineVariant = WarmPaperBorder
)

private val DarkColors = darkColorScheme(
    primary = SageDark,
    onPrimary = Color(0xFF0A2416),
    primaryContainer = SageContainerDark,
    onPrimaryContainer = SageOnContainerDark,
    secondary = SecondaryInkDark,
    onSecondary = QuietSlateBg,
    secondaryContainer = QuietSlateSurfaceVariant,
    onSecondaryContainer = PrimaryInkDark,
    tertiary = WarningInkDark,
    onTertiary = Color(0xFF261C0A),
    tertiaryContainer = WarningBgDark,
    onTertiaryContainer = WarningInkDark,
    error = ErrorInkDark,
    onError = Color(0xFF2E0D0D),
    errorContainer = ErrorBgDark,
    onErrorContainer = ErrorInkDark,
    background = QuietSlateBg,
    onBackground = PrimaryInkDark,
    surface = QuietSlateSurface,
    onSurface = PrimaryInkDark,
    surfaceVariant = QuietSlateSurfaceVariant,
    onSurfaceVariant = SecondaryInkDark,
    outlineVariant = QuietSlateBorder
)

private val ScreenSenseTypography = Typography(
    headlineSmall = TextStyle(
        fontSize = 24.sp,
        lineHeight = 30.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.2).sp
    ),
    titleLarge = TextStyle(
        fontSize = 20.sp,
        lineHeight = 26.sp,
        fontWeight = FontWeight.SemiBold
    ),
    titleMedium = TextStyle(
        fontSize = 17.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.SemiBold
    ),
    titleSmall = TextStyle(
        fontSize = 15.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.SemiBold
    ),
    bodyLarge = TextStyle(
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.Normal
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Normal
    ),
    bodySmall = TextStyle(
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.Normal
    ),
    labelLarge = TextStyle(
        fontSize = 14.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.Medium
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Medium
    ),
    labelSmall = TextStyle(
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.Medium
    )
)

internal val PillShape = RoundedCornerShape(999.dp)
internal val InputShape = RoundedCornerShape(12.dp)
internal val CardShape = RoundedCornerShape(16.dp)

@Composable
fun ScreenSenseTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = ScreenSenseTypography,
        content = content
    )
}

@Composable
fun ModernSectionCard(
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    borderColor: Color = MaterialTheme.colorScheme.outlineVariant,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = CardShape,
        colors = CardDefaults.cardColors(containerColor = containerColor),
        border = BorderStroke(1.dp, borderColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp), content = content)
    }
}

@Composable
fun StatusDot(
    color: Color,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(7.dp)
            .clip(CircleShape)
            .background(color)
    )
}

@Composable
fun StatusTag(
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = PillShape,
        color = containerColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            StatusDot(color = contentColor)
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = contentColor
            )
        }
    }
}

/**
 * Progressive-disclosure wrapper that keeps technical details tucked cleanly out of sight
 * until tapped (`expanded = false` by default).
 */
@Composable
fun ExpandableDetailsRow(
    title: String = "Details",
    modifier: Modifier = Modifier,
    initiallyExpanded: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    var expanded by remember(title) { mutableStateOf(initiallyExpanded) }

    Column(modifier = modifier.fillMaxWidth()) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Icon(
                imageVector = if (expanded) {
                    Icons.Rounded.KeyboardArrowUp
                } else {
                    Icons.Rounded.KeyboardArrowDown
                },
                contentDescription = if (expanded) "Hide $title" else "Show $title",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                content = content
            )
        }
    }
}
