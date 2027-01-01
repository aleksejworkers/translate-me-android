package app.translateme.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.translateme.R

/*
 * Two people, two colours: everything of the owner is pine (primary), everything of the other person is apricot (tertiary).
 * No other bright colour is used, except red for errors and for hanging up.
 */
private val Light = lightColorScheme(
    primary = Color(0xFF0B5D4E), onPrimary = Color.White,
    primaryContainer = Color(0xFFCFE6DC), onPrimaryContainer = Color(0xFF06352C),
    secondary = Color(0xFF3F4E48), onSecondary = Color.White,
    secondaryContainer = Color(0xFFDDE4DF), onSecondaryContainer = Color(0xFF18211D),
    tertiary = Color(0xFFFFB084), onTertiary = Color(0xFF3B1700),
    tertiaryContainer = Color(0xFFFFE0CE), onTertiaryContainer = Color(0xFF45200A),
    error = Color(0xFFB3261E), onError = Color.White,
    background = Color(0xFFF2F5F2), onBackground = Color(0xFF131A17),
    surface = Color(0xFFF2F5F2), onSurface = Color(0xFF131A17),
    surfaceVariant = Color(0xFFE3E9E4), onSurfaceVariant = Color(0xFF4C5953),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFAFCFA), surfaceContainer = Color(0xFFE9EEEA),
    surfaceContainerHigh = Color(0xFFE3E9E4), surfaceContainerHighest = Color(0xFFDDE4DF),
    outline = Color(0xFF74827B), outlineVariant = Color(0xFFCBD4CE),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF82D9BF), onPrimary = Color(0xFF00382D),
    primaryContainer = Color(0xFF123F35), onPrimaryContainer = Color(0xFFCBEEE1),
    secondary = Color(0xFFBCC9C2), onSecondary = Color(0xFF26302C),
    secondaryContainer = Color(0xFF2B3631), onSecondaryContainer = Color(0xFFDDE6E0),
    tertiary = Color(0xFFFFB68D), onTertiary = Color(0xFF451D02),
    tertiaryContainer = Color(0xFF4D2A16), onTertiaryContainer = Color(0xFFFFDFCD),
    error = Color(0xFFFFB4AB), onError = Color(0xFF690005),
    background = Color(0xFF0D1411), onBackground = Color(0xFFE3EAE5),
    surface = Color(0xFF0D1411), onSurface = Color(0xFFE3EAE5),
    surfaceVariant = Color(0xFF222B27), onSurfaceVariant = Color(0xFFAEBBB4),
    surfaceContainerLowest = Color(0xFF090E0C), surfaceContainerLow = Color(0xFF141C18), surfaceContainer = Color(0xFF19221E),
    surfaceContainerHigh = Color(0xFF222B27), surfaceContainerHighest = Color(0xFF2B3631),
    outline = Color(0xFF7F8D86), outlineVariant = Color(0xFF39453F),
)

private val Geologica = FontFamily(
    Font(R.font.geologica_regular, FontWeight.Normal),
    Font(R.font.geologica_semibold, FontWeight.SemiBold),
    Font(R.font.geologica_extrabold, FontWeight.ExtraBold),
)

private fun style(size: Int, line: Int, weight: FontWeight = FontWeight.Normal, spacing: Double = 0.0) =
    TextStyle(fontFamily = Geologica, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = spacing.sp)

private val Type = Typography(
    displayLarge = style(60, 64, FontWeight.ExtraBold, -1.5),
    displayMedium = style(48, 52, FontWeight.ExtraBold, -1.0),
    displaySmall = style(38, 44, FontWeight.ExtraBold, -0.8),
    headlineLarge = style(32, 38, FontWeight.ExtraBold, -0.6),
    headlineMedium = style(27, 34, FontWeight.SemiBold, -0.4),
    headlineSmall = style(23, 30, FontWeight.SemiBold, -0.2),
    titleLarge = style(20, 26, FontWeight.SemiBold),
    titleMedium = style(17, 22, FontWeight.SemiBold),
    titleSmall = style(15, 20, FontWeight.SemiBold),
    bodyLarge = style(16, 24),
    bodyMedium = style(14, 21),
    bodySmall = style(13, 18),
    labelLarge = style(15, 20, FontWeight.SemiBold),
    labelMedium = style(13, 18, FontWeight.SemiBold),
    labelSmall = style(12, 16, FontWeight.SemiBold),
)

@Composable
fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = if (isSystemInDarkTheme()) Dark else Light,
    shapes = Shapes(
        extraSmall = RoundedCornerShape(10.dp), small = RoundedCornerShape(14.dp), medium = RoundedCornerShape(18.dp),
        large = RoundedCornerShape(24.dp), extraLarge = RoundedCornerShape(32.dp),
    ),
    typography = Type,
    content = content,
)
