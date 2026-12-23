package org.bakimgunlugu.app

import androidx.annotation.ColorRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/** Renkler `res/values/colors.xml` ve `values-night/colors.xml` dosyalarından gelir; telefonun temasını izler. */
internal object Tint {
    val background @Composable get() = color(R.color.background)
    val surface @Composable get() = color(R.color.surface)
    val text @Composable get() = color(R.color.text)
    val muted @Composable get() = color(R.color.text_muted)
    val line @Composable get() = color(R.color.line)
    val accent @Composable get() = color(R.color.accent)
    val onAccent @Composable get() = color(R.color.on_accent)
    val accentSoft @Composable get() = color(R.color.accent_soft)
    val glucose @Composable get() = color(R.color.glucose)
    val glucoseBand @Composable get() = color(R.color.glucose_band)
    val insulin @Composable get() = color(R.color.insulin)
    val insulinBasal @Composable get() = color(R.color.insulin_basal)
    val insulinSoft @Composable get() = color(R.color.insulin_soft)
    val meal @Composable get() = color(R.color.meal)
    val mealSoft @Composable get() = color(R.color.meal_soft)
    val noticeBackground @Composable get() = color(R.color.notice_background)
    val noticeText @Composable get() = color(R.color.notice_text)
    val rangeVeryLow @Composable get() = color(R.color.range_very_low)
    val rangeLow @Composable get() = color(R.color.range_low)
    val rangeHigh @Composable get() = color(R.color.range_high)
    val rangeVeryHigh @Composable get() = color(R.color.range_very_high)
    val segmentTrack @Composable get() = color(R.color.segment_track)
    val segmentSelected @Composable get() = color(R.color.segment_selected)

    @Composable
    private fun color(@ColorRes id: Int) = colorResource(id)
}

/** Sistemin yazı tipi; rakamlar eşit genişliktedir. */
internal object Type {
    private fun style(size: Int, weight: Int = 400, line: Double = 1.4, spacing: Double = 0.0) = TextStyle(
        fontSize = size.sp, fontWeight = FontWeight(weight), lineHeight = (size * line).sp,
        letterSpacing = (spacing / size).em, fontFeatureSettings = "tnum",
    )

    val live = style(116, 600, 1.0, -5.0)
    val liveStale = style(76, 600, 1.0, -3.0)
    val entry = style(64, 600, 1.1, -2.0)
    val total = style(44, 600, 1.1, -1.5)
    val compare = style(32, 600, 1.25, -1.0)
    val question = style(24, 600, 1.25, -0.4)
    val dose = style(26, 600, 1.25)
    val title = style(20, 700, 1.2, -0.2)
    val section = style(17, 600)
    val body = style(16)
    val bodyStrong = style(16, 600)
    val label = style(15, 600)
    val secondary = style(14)
    val tab = style(12, 600, 1.3)
    val chart = style(12, 400, 1.3)
    val chartStrong = style(12, 600, 1.3)
}

internal val CardShape = RoundedCornerShape(22.dp)
internal val ButtonShape = RoundedCornerShape(18.dp)
internal val ControlShape = RoundedCornerShape(14.dp)
internal val IconShape = RoundedCornerShape(11.dp)

/** Duvar kâğıdından üretilen (Material You) renkler kullanılmaz. */
@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val base = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
    val colors = base.copy(
        primary = Tint.accent, onPrimary = Tint.onAccent, secondary = Tint.accent, onSecondary = Tint.onAccent,
        background = Tint.background, onBackground = Tint.text, surface = Tint.surface, onSurface = Tint.text,
        onSurfaceVariant = Tint.muted, outline = Tint.muted, outlineVariant = Tint.line,
        surfaceContainerHigh = Tint.surface, error = Tint.noticeText, onError = Tint.noticeBackground,
    )
    MaterialTheme(
        colorScheme = colors,
        typography = Typography(
            bodyLarge = Type.body, bodyMedium = Type.body, bodySmall = Type.secondary,
            headlineSmall = Type.title, titleLarge = Type.title, titleMedium = Type.section, labelLarge = Type.bodyStrong,
        ),
        content = content,
    )
}
