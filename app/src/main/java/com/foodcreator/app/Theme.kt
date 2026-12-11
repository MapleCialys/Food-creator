package com.foodcreator.app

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

// Charte « Marché frais » : crème, basilic pour l'action, tomate (tertiary) réservé aux rabais.
private val Light = lightColorScheme(
    primary = Color(0xFF2F6B4F), onPrimary = Color.White,
    primaryContainer = Color(0xFFDCEBE2), onPrimaryContainer = Color(0xFF1F4B37),
    secondary = Color(0xFF2F6B4F), onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCEBE2), onSecondaryContainer = Color(0xFF1F4B37),
    tertiary = Color(0xFFA33823), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFBE3DC), onTertiaryContainer = Color(0xFF7A2616),
    background = Color(0xFFFBF7F0), onBackground = Color(0xFF1F2A24),
    surface = Color(0xFFFBF7F0), onSurface = Color(0xFF1F2A24),
    surfaceVariant = Color(0xFFF1EBE1), onSurfaceVariant = Color(0xFF5C665F),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White, surfaceContainer = Color(0xFFF6F1E8),
    surfaceContainerHigh = Color(0xFFF1EBE1), surfaceContainerHighest = Color(0xFFECE5DA),
    outline = Color(0xFF8C958E), outlineVariant = Color(0xFFE6DFD3),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF7FC4A0), onPrimary = Color(0xFF0E2A1C),
    primaryContainer = Color(0xFF24402F), onPrimaryContainer = Color(0xFFCDE8D8),
    secondary = Color(0xFF7FC4A0), onSecondary = Color(0xFF0E2A1C),
    secondaryContainer = Color(0xFF24402F), onSecondaryContainer = Color(0xFFCDE8D8),
    tertiary = Color(0xFFFF8A70), onTertiary = Color(0xFF4A1206),
    tertiaryContainer = Color(0xFF4A2219), onTertiaryContainer = Color(0xFFFFD9CF),
    background = Color(0xFF141A16), onBackground = Color(0xFFEEF1EC),
    surface = Color(0xFF141A16), onSurface = Color(0xFFEEF1EC),
    surfaceVariant = Color(0xFF26302A), onSurfaceVariant = Color(0xFFA7B0A9),
    surfaceContainerLowest = Color(0xFF1E2620), surfaceContainerLow = Color(0xFF1E2620), surfaceContainer = Color(0xFF222B25),
    surfaceContainerHigh = Color(0xFF26302A), surfaceContainerHighest = Color(0xFF2B352E),
    outline = Color(0xFF6F7A72), outlineVariant = Color(0xFF2E3832),
)

private val Jakarta = FontFamily(
    Font(R.font.plus_jakarta_sans_400, FontWeight.Normal),
    Font(R.font.plus_jakarta_sans_500, FontWeight.Medium),
    Font(R.font.plus_jakarta_sans_600, FontWeight.SemiBold),
    Font(R.font.plus_jakarta_sans_700, FontWeight.Bold),
    Font(R.font.plus_jakarta_sans_800, FontWeight.ExtraBold),
)

private fun TextStyle.jakarta(weight: FontWeight, tight: Boolean = false) =
    copy(fontFamily = Jakarta, fontWeight = weight, letterSpacing = if (tight) (-0.4).sp else letterSpacing)

private val Base = Typography()
private val PopoteType = Typography(
    displayLarge = Base.displayLarge.jakarta(FontWeight.ExtraBold, true),
    displayMedium = Base.displayMedium.jakarta(FontWeight.ExtraBold, true),
    displaySmall = Base.displaySmall.jakarta(FontWeight.ExtraBold, true),
    headlineLarge = Base.headlineLarge.jakarta(FontWeight.ExtraBold, true),
    headlineMedium = Base.headlineMedium.jakarta(FontWeight.ExtraBold, true),
    headlineSmall = Base.headlineSmall.jakarta(FontWeight.ExtraBold, true),
    titleLarge = Base.titleLarge.jakarta(FontWeight.Bold),
    titleMedium = Base.titleMedium.jakarta(FontWeight.Bold),
    titleSmall = Base.titleSmall.jakarta(FontWeight.Bold),
    bodyLarge = Base.bodyLarge.jakarta(FontWeight.Normal),
    bodyMedium = Base.bodyMedium.jakarta(FontWeight.Normal),
    bodySmall = Base.bodySmall.jakarta(FontWeight.Normal),
    labelLarge = Base.labelLarge.jakarta(FontWeight.Bold),
    labelMedium = Base.labelMedium.jakarta(FontWeight.SemiBold),
    labelSmall = Base.labelSmall.jakarta(FontWeight.SemiBold),
)

private val PopoteShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(24.dp), extraLarge = RoundedCornerShape(32.dp),
)

/** Thème Popote; suit le mode clair ou sombre du téléphone. */
@Composable
fun PopoteTheme(content: @Composable () -> Unit) =
    MaterialTheme(if (isSystemInDarkTheme()) Dark else Light, PopoteShapes, PopoteType, content)
