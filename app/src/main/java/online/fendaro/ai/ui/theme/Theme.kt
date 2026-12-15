package online.fendaro.ai.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import online.fendaro.ai.data.prefs.ThemeMode

val Violet = Color(0xFF7C6CFF)
val Teal = Color(0xFF3DDBD9)
val Coral = Color(0xFFFF8A65)

private val Dark = darkColorScheme(
    primary = Violet,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF2A2463),
    onPrimaryContainer = Color(0xFFE4DFFF),
    secondary = Teal,
    onSecondary = Color(0xFF00201F),
    secondaryContainer = Color(0xFF0F3B3A),
    onSecondaryContainer = Color(0xFFB8F5F3),
    tertiary = Coral,
    background = Color(0xFF0B0D12),
    onBackground = Color(0xFFE7E9EE),
    surface = Color(0xFF0B0D12),
    onSurface = Color(0xFFE7E9EE),
    surfaceVariant = Color(0xFF1A1E27),
    onSurfaceVariant = Color(0xFFA9B0BE),
    surfaceContainerLowest = Color(0xFF07080C),
    surfaceContainerLow = Color(0xFF11141B),
    surfaceContainer = Color(0xFF151922),
    surfaceContainerHigh = Color(0xFF1B202A),
    surfaceContainerHighest = Color(0xFF232937),
    outline = Color(0xFF3A4152),
    outlineVariant = Color(0xFF262C39),
    error = Color(0xFFFF6B6B),
)

private val Light = lightColorScheme(
    primary = Color(0xFF5B4BE0),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE6E2FF),
    onPrimaryContainer = Color(0xFF1A1060),
    secondary = Color(0xFF0E8C8A),
    secondaryContainer = Color(0xFFD0F5F4),
    onSecondaryContainer = Color(0xFF00302F),
    tertiary = Color(0xFFD9480F),
    background = Color(0xFFFAFAFC),
    onBackground = Color(0xFF14161C),
    surface = Color(0xFFFAFAFC),
    onSurface = Color(0xFF14161C),
    surfaceVariant = Color(0xFFEDEEF3),
    onSurfaceVariant = Color(0xFF545A68),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF4F5F8),
    surfaceContainer = Color(0xFFEFF0F4),
    surfaceContainerHigh = Color(0xFFE9EAF0),
    surfaceContainerHighest = Color(0xFFE2E4EB),
    outline = Color(0xFFC3C7D1),
    outlineVariant = Color(0xFFDDE0E7),
)

private val AppTypography = Typography().let { t ->
    t.copy(
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        bodyLarge = t.bodyLarge.copy(fontSize = 16.sp, lineHeight = 24.sp),
        bodyMedium = t.bodyMedium.copy(lineHeight = 21.sp),
        labelLarge = t.labelLarge.copy(fontWeight = FontWeight.SemiBold),
    )
}

val MonoStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun isDark(mode: ThemeMode): Boolean = when (mode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.DARK -> true
    ThemeMode.LIGHT -> false
}

@Composable
fun FendaroTheme(mode: ThemeMode, dynamic: Boolean, content: @Composable () -> Unit) {
    val dark = isDark(mode)
    val ctx = LocalContext.current
    val scheme = when {
        dynamic && Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> Dark
        else -> Light
    }
    MaterialTheme(colorScheme = scheme, typography = AppTypography, shapes = AppShapes, content = content)
}
