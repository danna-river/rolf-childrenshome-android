package org.rolf.field.core.designsystem

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

/* The web app's --radius is 0.625rem (10px); scale steps mirror its theme. */
private val RolfShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(10.dp),
    large = RoundedCornerShape(14.dp),
    extraLarge = RoundedCornerShape(18.dp),
)

private val RolfLightColorScheme = lightColorScheme(
    primary = RolfColors.Navy,
    onPrimary = RolfColors.Ice,
    primaryContainer = RolfColors.Sky,
    onPrimaryContainer = RolfColors.Navy,
    secondary = RolfColors.Teal,
    onSecondary = RolfColors.Navy,
    secondaryContainer = RolfColors.Sky,
    onSecondaryContainer = RolfColors.Navy,
    tertiary = RolfColors.TealDark,
    onTertiary = RolfColors.Ice,
    background = RolfColors.Ice,
    onBackground = RolfColors.TextPrimary,
    surface = androidx.compose.ui.graphics.Color.White,
    onSurface = RolfColors.TextPrimary,
    surfaceVariant = RolfColors.Stone,
    onSurfaceVariant = RolfColors.TextMuted,
    outline = RolfColors.Stone,
    outlineVariant = RolfColors.Stone,
    error = RolfColors.Danger,
    onError = androidx.compose.ui.graphics.Color.White,
    errorContainer = RolfColors.DangerContainer,
    onErrorContainer = RolfColors.Danger,
)

/** Staff-facing field app is light-only, matching the web dashboard. */
@Composable
fun RolfFieldTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = RolfLightColorScheme,
        typography = RolfTypography,
        shapes = RolfShapes,
        content = content,
    )
}
