package com.kineticcap.mocap.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.kineticcap.mocap.domain.model.ThemePreference

/**
 * Dual-mode precision biomechanics palette:
 * - **Night studio (Dark):** Anodized optical slate `#12151B` with chalk scale markings `#F2F0EB`
 * - **Daylight lab (Bright):** Clinical optical white `#F4F7FA` with crisp instrument cards `#FFFFFF` and deep ink `#111822`
 *
 * Bilateral limb hues remain strictly dedicated to anatomical Right (Cyan-Teal) and Left (Optical Amber).
 */
@Immutable
data class KineticColorTokens(
    val isDark: Boolean,
    val canvasBg: Color,
    val surfacePanel: Color,
    val elevatedSurface: Color,
    val viewportWell: Color,
    val hairline: Color,
    val inkPrimary: Color,
    val inkSecondary: Color,
    val sagittalTeal: Color,
    val contralateralAmber: Color,
    val onAccent: Color,
    val trackingLocked: Color,
    val recordingSignal: Color,
    val cautionGold: Color,
    val scrimOverlay: Color
)

val NightStudioColors = KineticColorTokens(
    isDark = true,
    canvasBg = Color(0xFF12151B),
    surfacePanel = Color(0xFF1A1E27),
    elevatedSurface = Color(0xFF232935),
    viewportWell = Color(0xFF0E1117),
    hairline = Color(0xFF2B3240),
    inkPrimary = Color(0xFFF2F0EB),
    inkSecondary = Color(0xFF9BA3B0),
    sagittalTeal = Color(0xFF19B3A6),
    contralateralAmber = Color(0xFFF08C3A),
    onAccent = Color(0xFF081C1A),
    trackingLocked = Color(0xFF2CC97E),
    recordingSignal = Color(0xFFE55353),
    cautionGold = Color(0xFFE6B84D),
    scrimOverlay = Color(0xCC0B0E13)
)

val DaylightLabColors = KineticColorTokens(
    isDark = false,
    canvasBg = Color(0xFFF4F7FA),
    surfacePanel = Color(0xFFFFFFFF),
    elevatedSurface = Color(0xFFE9EEF4),
    viewportWell = Color(0xFFEDF2F7),
    hairline = Color(0xFFD5DEE8),
    inkPrimary = Color(0xFF111822),
    inkSecondary = Color(0xFF516072),
    sagittalTeal = Color(0xFF0E9488),
    contralateralAmber = Color(0xFFD6711E),
    onAccent = Color(0xFFFFFFFF),
    trackingLocked = Color(0xFF15995B),
    recordingSignal = Color(0xFFD63B3B),
    cautionGold = Color(0xFFC28514),
    scrimOverlay = Color(0xB80E1621)
)

val LocalKineticColors = staticCompositionLocalOf { NightStudioColors }

object KineticTheme {
    val colors: KineticColorTokens
        @Composable
        @ReadOnlyComposable
        get() = LocalKineticColors.current
}

/**
 * Invariant optical constants used over live photographic camera feeds.
 */
object KineticPalette {
    val ObsidianSlate = Color(0xFF12151B)
    val GoniometerPanel = Color(0xFF1A1E27)
    val ElevatedInstrument = Color(0xFF232935)
    val PanelHairline = Color(0xFF2B3240)

    val CalibrationChalk = Color(0xFFF2F0EB)
    val MutedSteel = Color(0xFF9BA3B0)

    val SagittalTeal = Color(0xFF19B3A6)
    val ContralateralAmber = Color(0xFFF08C3A)

    val TrackingLocked = Color(0xFF2CC97E)
    val RecordingSignal = Color(0xFFE55353)
    val CautionGold = Color(0xFFE6B84D)
}

private val NightMaterialScheme = darkColorScheme(
    primary = NightStudioColors.sagittalTeal,
    onPrimary = NightStudioColors.onAccent,
    primaryContainer = Color(0xFF134E49),
    onPrimaryContainer = NightStudioColors.inkPrimary,
    secondary = NightStudioColors.contralateralAmber,
    onSecondary = Color(0xFF2B1503),
    secondaryContainer = Color(0xFF4F2E12),
    onSecondaryContainer = NightStudioColors.inkPrimary,
    background = NightStudioColors.canvasBg,
    onBackground = NightStudioColors.inkPrimary,
    surface = NightStudioColors.surfacePanel,
    onSurface = NightStudioColors.inkPrimary,
    surfaceVariant = NightStudioColors.elevatedSurface,
    onSurfaceVariant = NightStudioColors.inkSecondary,
    outline = NightStudioColors.hairline,
    error = NightStudioColors.recordingSignal
)

private val DaylightMaterialScheme = lightColorScheme(
    primary = DaylightLabColors.sagittalTeal,
    onPrimary = DaylightLabColors.onAccent,
    primaryContainer = Color(0xFFD5F3F0),
    onPrimaryContainer = Color(0xFF073B36),
    secondary = DaylightLabColors.contralateralAmber,
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFFCE8D5),
    onSecondaryContainer = Color(0xFF4A2204),
    background = DaylightLabColors.canvasBg,
    onBackground = DaylightLabColors.inkPrimary,
    surface = DaylightLabColors.surfacePanel,
    onSurface = DaylightLabColors.inkPrimary,
    surfaceVariant = DaylightLabColors.elevatedSurface,
    onSurfaceVariant = DaylightLabColors.inkSecondary,
    outline = DaylightLabColors.hairline,
    error = DaylightLabColors.recordingSignal
)

val TabularTelemetryStyle = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontFeatureSettings = "tnum",
    fontWeight = FontWeight.Medium
)

val AngleHeroStyle = TextStyle(
    fontFamily = FontFamily.Serif,
    fontWeight = FontWeight.Medium,
    fontSize = 60.sp,
    lineHeight = 64.sp,
    letterSpacing = (-1.4).sp,
    fontFeatureSettings = "tnum"
)

val QuietTitleStyle = TextStyle(
    fontFamily = FontFamily.Serif,
    fontWeight = FontWeight.Medium,
    fontSize = 26.sp,
    lineHeight = 32.sp,
    letterSpacing = (-0.4).sp
)

private val InstrumentTypography = Typography(
    headlineSmall = QuietTitleStyle,
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 21.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    )
)

@Composable
fun KineticCapTheme(
    themePreference: ThemePreference = ThemePreference.DARK,
    content: @Composable () -> Unit
) {
    val useDark = when (themePreference) {
        ThemePreference.DARK -> true
        ThemePreference.LIGHT -> false
        ThemePreference.SYSTEM -> isSystemInDarkTheme()
    }
    val tokens = if (useDark) NightStudioColors else DaylightLabColors
    val scheme = if (useDark) NightMaterialScheme else DaylightMaterialScheme

    CompositionLocalProvider(LocalKineticColors provides tokens) {
        MaterialTheme(
            colorScheme = scheme,
            typography = InstrumentTypography,
            content = content
        )
    }
}
