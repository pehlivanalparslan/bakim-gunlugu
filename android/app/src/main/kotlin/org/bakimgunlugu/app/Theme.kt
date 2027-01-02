package org.bakimgunlugu.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import org.bakimgunlugu.core.Design

/** Renkler design/designs.json dosyasından gelir; seçili tasarımı ve telefonun temasını izler. */
internal object Tint {
    val background @Composable get() = of("background")
    val surface @Composable get() = of("surface")
    val text @Composable get() = of("text")
    val muted @Composable get() = of("textMuted")
    val line @Composable get() = of("line")
    val accent @Composable get() = of("accent")
    val onAccent @Composable get() = of("onAccent")
    val accentSoft @Composable get() = of("accentSoft")
    val glucose @Composable get() = of("glucose")
    val glucoseBand @Composable get() = of("glucoseBand")
    val insulin @Composable get() = of("insulin")
    val insulinBasal @Composable get() = of("insulinBasal")
    val insulinSoft @Composable get() = of("insulinSoft")
    val meal @Composable get() = of("meal")
    val mealSoft @Composable get() = of("mealSoft")
    val noticeBackground @Composable get() = of("noticeBackground")
    val noticeText @Composable get() = of("noticeText")
    val rangeVeryLow @Composable get() = of("rangeVeryLow")
    val rangeLow @Composable get() = of("rangeLow")
    val rangeHigh @Composable get() = of("rangeHigh")
    val rangeVeryHigh @Composable get() = of("rangeVeryHigh")
    val segmentTrack @Composable get() = of("segmentTrack")
    val segmentSelected @Composable get() = of("segmentSelected")
    val sky @Composable get() = of("sky")
    val onSky @Composable get() = of("onSky")
    val onSkyMuted @Composable get() = of("onSkyMuted")
    val ridge @Composable get() = of("ridge")
    val ground @Composable get() = of("ground")
    val onGround @Composable get() = of("onGround")
    val onGroundMuted @Composable get() = of("onGroundMuted")
    val groundButton @Composable get() = of("groundButton")
    val sun @Composable get() = of("sun")
    val add @Composable get() = of("add")
    val onAdd @Composable get() = of("onAdd")
    val chartHigh @Composable get() = of("chartHigh")
    val chartHighEdge @Composable get() = of("chartHighEdge")
    val chartLow @Composable get() = of("chartLow")
    val chartUrgent @Composable get() = of("chartUrgent")
    val curve @Composable get() = of("curve")
    val lowCard @Composable get() = of("lowCard")
    val lowDeep @Composable get() = of("lowDeep")
    val onLow @Composable get() = of("onLow")
    val staleCard @Composable get() = of("staleCard")
    val onStale @Composable get() = of("onStale")
    val blockA @Composable get() = of("blockA")
    val blockB @Composable get() = of("blockB")
    val blockC @Composable get() = of("blockC")
    val blockD @Composable get() = of("blockD")
    val onBlockD @Composable get() = of("onBlockD")

    /** Seçim ekranındaki örnekler, seçili olmayan tasarımın rengini de okur. */
    @Composable
    fun of(name: String, design: Design = AppDesign.current): Color = AppDesign.color(design, name, isSystemInDarkTheme(), LocalHighContrast.current)
}

/** Seçili tasarımın yazı tipi; rakamlar eşit genişliktedir. */
internal object Type {
    fun style(size: Int, weight: Int = 400, line: Double = 1.4, spacing: Double = 0.0, number: Boolean = false, design: Design = AppDesign.current) = TextStyle(
        fontFamily = AppDesign.font(design, number), fontSize = size.sp, fontWeight = FontWeight(weight), lineHeight = (size * line).sp,
        letterSpacing = (spacing / size).em, fontFeatureSettings = "tnum",
    )

    val live get() = style(116, 600, 1.0, -5.0, number = true)
    /** Sensörün ölçebildiği aralığın dışında sayı yerine yazan sözcük. */
    val liveWord get() = style(76, 600, 1.0, -3.0, number = true)
    /** Eski ölçümde değerin yerinde yazan "Güncel değil". */
    val liveStale get() = style(40, 600, 1.15, -1.0)
    val entry get() = style(64, 600, 1.1, -2.0, number = true)
    val total get() = style(44, 600, 1.1, -1.5, number = true)
    val compare get() = style(32, 600, 1.25, -1.0, number = true)
    val question get() = style(24, 600, 1.25, -0.4)
    val dose get() = style(26, 600, 1.25)
    val title get() = style(20, 700, 1.2, -0.2)
    val section get() = style(17, 600)
    val body get() = style(16)
    val bodyStrong get() = style(16, 600)
    val label get() = style(15, 600)
    val secondary get() = style(14)
    val tab get() = style(12, 600, 1.3)
    val chart get() = style(12, 400, 1.3)
    val chartStrong get() = style(12, 600, 1.3)
}

internal val CardShape get() = RoundedCornerShape(AppDesign.current.card.dp)
internal val ButtonShape get() = RoundedCornerShape(AppDesign.current.button.dp)
internal val ControlShape get() = RoundedCornerShape(AppDesign.current.control.dp)
internal val IconShape get() = RoundedCornerShape(AppDesign.current.icon.dp)

/** Duvar kâğıdından üretilen (Material You) renkler kullanılmaz. */
@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    // İlk çizimden önce bir kez okunur.
    remember(context) {
        Ease.load(context)
        AppDesign.restore(context)
        context
    }
    CompositionLocalProvider(
        LocalHighContrast provides (Ease.now.contrast || systemContrast()),
        // Küçük görünen denetimlerin dokunma alanı da büyür.
        LocalMinimumInteractiveComponentSize provides (if (Ease.now.big) 60.dp else 48.dp),
    ) { Themed(content) }
}

@Composable
private fun Themed(content: @Composable () -> Unit) {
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
