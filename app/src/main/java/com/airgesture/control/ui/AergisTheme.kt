package com.airgesture.control.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal object AergisColors {
    val Background = Color(0xFF0B1120)
    val Surface = Color(0xFF111B2D)
    val Raised = Color(0xFF1B2940)
    val Deep = Color(0xFF071522)
    val Outline = Color(0xFF33475F)
    val Text = Color(0xFFF3F7FC)
    val Muted = Color(0xFFADC0D5)
    val Silver = Color(0xFFDCE7F2)
    // Legacy token names retained so every existing screen inherits the updated palette.
    val Purple = Color(0xFF86EBDD)
    val Stage = Color(0xFF123640)
    val StageShadow = Color(0xFF14273B)
    val OnStage = Color(0xFFEBFDFA)
    val StageHint = Color(0xFFBCDBE3)
    val Yellow = Color(0xFF86EBDD)
    val Cyan = Color(0xFF9CCEFF)
    val Success = Color(0xFF93E7BC)
    val Caution = Color(0xFFFFD68F)
    val Error = Color(0xFFFFA9B9)
}

internal object AergisSpace {
    val Tiny = 4.dp
    val Small = 8.dp
    val Medium = 12.dp
    val Content = 16.dp
    val Section = 24.dp
    val Large = 32.dp
}

internal object AergisShapes {
    val Card = RoundedCornerShape(18.dp)
    val Stage = RoundedCornerShape(24.dp)
    val Control = RoundedCornerShape(12.dp)
    val Chip = RoundedCornerShape(14.dp)
    val Segment = RoundedCornerShape(12.dp)
    /** Aergis brand detail: used sparingly, for the primary command and brand marks only. */
    val Brand = RoundedCornerShape(14.dp)
}

internal object AergisType {
    /** Compact wordmark. */
    val Brand = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 20.sp, lineHeight = 26.sp,
        fontWeight = FontWeight.Bold, letterSpacing = .1.sp)
    /** Tabular numerals so changing telemetry does not jitter horizontally. */
    val Telemetry = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 20.sp, lineHeight = 26.sp,
        fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum")
}

private val colors = darkColorScheme(
    primary = AergisColors.Yellow, onPrimary = AergisColors.Deep,
    primaryContainer = AergisColors.Raised, onPrimaryContainer = AergisColors.Text,
    secondary = AergisColors.Purple, onSecondary = AergisColors.Deep,
    secondaryContainer = AergisColors.Raised, onSecondaryContainer = AergisColors.Text,
    background = AergisColors.Background, onBackground = AergisColors.Text,
    surface = AergisColors.Surface, onSurface = AergisColors.Text,
    surfaceVariant = AergisColors.Raised, onSurfaceVariant = AergisColors.Muted,
    surfaceContainer = AergisColors.Surface, surfaceContainerHigh = AergisColors.Raised,
    outline = AergisColors.Muted, outlineVariant = AergisColors.Outline,
    error = AergisColors.Error, onError = AergisColors.Deep,
    errorContainer = Color(0xFF472633), onErrorContainer = AergisColors.Text
)

private fun style(size: Int, height: Int, weight: FontWeight = FontWeight.Normal) = TextStyle(
    fontFamily = FontFamily.SansSerif, fontSize = size.sp, lineHeight = height.sp, fontWeight = weight
)

private val typography = Typography(
    displaySmall = style(42, 44, FontWeight.Bold).copy(letterSpacing = (-1.6).sp),
    headlineLarge = style(36, 40, FontWeight.Bold).copy(letterSpacing = (-1.3).sp),
    headlineMedium = style(28, 33, FontWeight.Bold).copy(letterSpacing = (-.7).sp),
    headlineSmall = style(22, 28, FontWeight.Bold).copy(letterSpacing = (-.4).sp),
    titleLarge = style(20, 26, FontWeight.Medium),
    titleMedium = style(18, 24, FontWeight.Medium),
    titleSmall = style(16, 22, FontWeight.Medium),
    bodyLarge = style(16, 24), bodyMedium = style(14, 20), bodySmall = style(12, 18),
    labelLarge = style(14, 20, FontWeight.SemiBold),
    labelMedium = style(12, 16, FontWeight.Medium), labelSmall = style(11, 16, FontWeight.Bold).copy(letterSpacing = .85.sp)
)

@Composable
internal fun AergisTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = colors, typography = typography,
        shapes = Shapes(small = AergisShapes.Control, medium = AergisShapes.Control, large = AergisShapes.Card),
        content = content
    )
}
