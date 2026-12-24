package org.bakimgunlugu.app

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.max

/** Erişilebilirlik seçimleri. Yalnız bu telefonda saklanır; sağlık verisi içermez. */
internal data class EasePrefs(val text: Int = 100, val contrast: Boolean = false, val big: Boolean = false, val speak: Boolean = false)

internal val textSizes = listOf(100, 125, 150, 175)

internal object Ease {
    var now by mutableStateOf(EasePrefs())
        private set

    private fun file(context: Context) = context.getSharedPreferences("erisilebilirlik", Context.MODE_PRIVATE)

    fun read(context: Context) = file(context).let {
        EasePrefs(it.getInt("text", 100).takeIf(textSizes::contains) ?: 100, it.getBoolean("contrast", false), it.getBoolean("big", false), it.getBoolean("speak", false))
    }

    fun load(context: Context) { now = read(context) }

    fun change(context: Context, next: EasePrefs) {
        now = next
        file(context).edit().putInt("text", next.text).putBoolean("contrast", next.contrast).putBoolean("big", next.big).putBoolean("speak", next.speak).apply()
    }

    /** Telefonun kendi yazı boyutunun üstüne eklenir; ikisi birlikte ekranı taşırmasın diye iki katta durur. */
    fun fontScale(system: Float, percent: Int) = (system * percent / 100).coerceAtMost(max(system, 2f))

    /** Etkinliğin yapılandırması: açılan pencereler ve saat seçici de büyür. Seçim yoksa null. */
    fun configuration(base: Context): Configuration? {
        val percent = read(base).text
        return if (percent == 100) null else Configuration().apply { fontScale = fontScale(base.resources.configuration.fontScale, percent) }
    }
}

internal val LocalHighContrast = staticCompositionLocalOf { false }

/** Android 14 ve sonrasındaki "renk karşıtlığı" ayarı en yükseğe yakınsa seçim gerekmeden uygulanır. */
@Composable
internal fun systemContrast(): Boolean {
    if (Build.VERSION.SDK_INT < 34) return false
    val context = LocalContext.current
    val modes = remember { context.getSystemService(UiModeManager::class.java) } ?: return false
    var contrast by remember { mutableStateOf(modes.contrast) }
    DisposableEffect(modes) {
        val listener = UiModeManager.ContrastChangeListener { contrast = it }
        modes.addContrastChangeListener(context.mainExecutor, listener)
        onDispose { modes.removeContrastChangeListener(listener) }
    }
    return contrast >= 0.5f
}

/** "Büyük düğmeler" açıkken dokunulan yerin yüksekliği artar. */
internal fun tall(usual: Int): Dp = (if (Ease.now.big) usual + 14 else usual).dp
