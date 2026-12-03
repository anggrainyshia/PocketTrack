package com.example.pockettrack.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The tinted rounded-square icon tile reused for category icons across Home, Budget,
 * Categories, Goals and Notifications — previously hand-rolled slightly differently on
 * each screen (see the design review's "visual polish & consistency" finding).
 */
@Composable
fun IconTile(
    emoji: String,
    tint: Color = MaterialTheme.colorScheme.primary,
    size: Dp = 44.dp,
    tintAlpha: Float = 0.15f,
    cornerRadiusFraction: Float = 0.32f
) {
    Box(
        Modifier
            .size(size)
            .background(tint.copy(alpha = tintAlpha), RoundedCornerShape(size * cornerRadiusFraction)),
        contentAlignment = Alignment.Center
    ) {
        Text(emoji, fontSize = (size.value * 0.45f).sp)
    }
}

/** Parses a hex color string, falling back to a neutral gray on malformed input. */
fun safeParseColor(hex: String, fallback: Color = Color.Gray): Color =
    try { Color(android.graphics.Color.parseColor(hex)) } catch (e: Exception) { fallback }
