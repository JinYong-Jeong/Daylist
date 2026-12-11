package app.daylist.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.activity.compose.LocalActivity
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val Light = lightColorScheme(
    primary = Color(0xFF765342), onPrimary = Color.White,
    primaryContainer = Color(0xFFEEDFCF), onPrimaryContainer = Color(0xFF503829),
    inversePrimary = Color(0xFFDEB997),
    secondary = Color(0xFF7D6858), onSecondary = Color.White,
    secondaryContainer = Color(0xFFECE2D8), onSecondaryContainer = Color(0xFF503E30),
    tertiary = Color(0xFF89633F), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFF1DFC8), onTertiaryContainer = Color(0xFF50391F),
    background = Color(0xFFFAF7F2), onBackground = Color(0xFF34281F),
    surface = Color(0xFFFFFCF8), onSurface = Color(0xFF34281F),
    surfaceVariant = Color(0xFFF0E9E0), onSurfaceVariant = Color(0xFF78695D),
    surfaceTint = Color(0xFF765342),
    surfaceDim = Color(0xFFE5DBD1), surfaceBright = Color(0xFFFFFCF8),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF7F1EA),
    surfaceContainer = Color(0xFFF1EAE2), surfaceContainerHigh = Color(0xFFECE2D8),
    surfaceContainerHighest = Color(0xFFE5D9CC),
    inverseSurface = Color(0xFF392E26), inverseOnSurface = Color(0xFFF6ECE2),
    outline = Color(0xFFAC9988), outlineVariant = Color(0xFFE3D8CC),
    error = Color(0xFFAA5745), onError = Color.White,
    errorContainer = Color(0xFFF6E9E1), onErrorContainer = Color(0xFF6B2D22),
)
private val Dark = darkColorScheme(
    primary = Color(0xFFDEB997), onPrimary = Color(0xFF422A1B),
    primaryContainer = Color(0xFF4C392D), onPrimaryContainer = Color(0xFFF2E0CE),
    inversePrimary = Color(0xFF765342),
    secondary = Color(0xFFCDBBA9), onSecondary = Color(0xFF392B20),
    secondaryContainer = Color(0xFF403329), onSecondaryContainer = Color(0xFFEADAC9),
    tertiary = Color(0xFFE0BF94), onTertiary = Color(0xFF432F18),
    tertiaryContainer = Color(0xFF53412D), onTertiaryContainer = Color(0xFFF3E0C6),
    background = Color(0xFF201916), onBackground = Color(0xFFF0E6DC),
    surface = Color(0xFF2A221D), onSurface = Color(0xFFF0E6DC),
    surfaceVariant = Color(0xFF382E26), onSurfaceVariant = Color(0xFFC0AE9C),
    surfaceTint = Color(0xFFDEB997),
    surfaceDim = Color(0xFF201916), surfaceBright = Color(0xFF473A31),
    surfaceContainerLowest = Color(0xFF191310), surfaceContainerLow = Color(0xFF271F1A),
    surfaceContainer = Color(0xFF30261F), surfaceContainerHigh = Color(0xFF3A2F27),
    surfaceContainerHighest = Color(0xFF46392F),
    inverseSurface = Color(0xFFEEE2D6), inverseOnSurface = Color(0xFF392E26),
    outline = Color(0xFF96816D), outlineVariant = Color(0xFF4C3D31),
    error = Color(0xFFEDAD98), onError = Color(0xFF54281D),
    errorContainer = Color(0xFF482E28), onErrorContainer = Color(0xFFF5D9CD),
)
@Composable fun DaylistTheme(theme: String, content: @Composable () -> Unit) {
    val dark = theme == "dark" || (theme == "system" && isSystemInDarkTheme())
    val activity = LocalActivity.current as? ComponentActivity
    SideEffect {
        val bar = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
            else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        activity?.enableEdgeToEdge(statusBarStyle = bar, navigationBarStyle = bar)
    }
    MaterialTheme(colorScheme = if (dark) Dark else Light,
        typography = Typography(
            headlineLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 34.sp, lineHeight = 43.sp, letterSpacing = (-1).sp),
            headlineMedium = TextStyle(fontWeight = FontWeight.Bold, fontSize = 26.sp, letterSpacing = (-0.8).sp),
            titleLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 20.sp, letterSpacing = (-0.5).sp),
            bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, letterSpacing = (-0.3).sp),
            bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp),
            labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.4.sp),
        ), content = content)
}
