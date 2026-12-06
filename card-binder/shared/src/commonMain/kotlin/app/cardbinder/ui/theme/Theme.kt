package app.cardbinder.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object BinderColors {
    val Leather = Color(0xFF1B2230)
    val LeatherDark = Color(0xFF121722)
    val Page = Color(0xFF242C3D)
    val Pocket = Color(0x14FFFFFF)
    val PocketBorder = Color(0x33FFFFFF)
    val Stitch = Color(0x55E0B354)
    val Gold = Color(0xFFE0B354)
    val OnGold = Color(0xFF2A1E00)
    val AutoFilled = Color(0xFF7BD88F)
}

private val scheme = darkColorScheme(
    primary = BinderColors.Gold,
    onPrimary = BinderColors.OnGold,
    primaryContainer = Color(0xFF4A3B12),
    onPrimaryContainer = Color(0xFFFFE2A0),
    secondary = Color(0xFF8EC5FF),
    onSecondary = Color(0xFF00315A),
    secondaryContainer = Color(0xFF2B3B55),
    onSecondaryContainer = Color(0xFFD5E4FF),
    background = BinderColors.Leather,
    onBackground = Color(0xFFE6E8EE),
    surface = BinderColors.Leather,
    onSurface = Color(0xFFE6E8EE),
    surfaceVariant = Color(0xFF2C3447),
    onSurfaceVariant = Color(0xFFBFC6D6),
    surfaceContainer = Color(0xFF222A3A),
    surfaceContainerHigh = Color(0xFF2A3244),
    surfaceContainerHighest = Color(0xFF323B4F),
    outline = Color(0xFF59627A),
    error = Color(0xFFFFB4AB),
)

@Composable
fun CardBinderTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}
