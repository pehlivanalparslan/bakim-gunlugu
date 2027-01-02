package org.bakimgunlugu.app

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.bakimgunlugu.core.Forecast
import org.bakimgunlugu.core.tr

/** Tahmini seyir eğrisinin açık olup olmadığı; seçilmediyse açıktır. Yalnız bu telefonda saklanır, sağlık verisi içermez. */
internal object ForecastChoice {
    private fun file(context: Context) = context.getSharedPreferences("tahmin", Context.MODE_PRIVATE)
    fun isOn(context: Context) = file(context).getBoolean("on", true)
    fun turn(context: Context, on: Boolean) = file(context).edit().putBoolean("on", on).apply()
}

/** Tahmin kapalıyken [forecast] null'dur. */
@Composable
internal fun ForecastNote(forecast: Forecast?, turn: (Boolean) -> Unit) =
    Column(Modifier.padding(horizontal = 16.dp).padding(top = 6.dp), Arrangement.spacedBy(4.dp)) {
        ToggleRow(tr("Tahmini seyir"), forecast != null, true, turn)
        forecast?.warning()?.let { Notice { NoticeText(it) } }
        forecast?.notes()?.forEach { Small(it) }
    }

/** Canlı grafik ve tahmini; seçim değişince ikisi birlikte yenilenir. */
@Composable
internal fun rememberForecastChoice(): Pair<Boolean, (Boolean) -> Unit> {
    val context = LocalContext.current
    var on by remember { mutableStateOf(ForecastChoice.isOn(context)) }
    return on to { ForecastChoice.turn(context, it); on = it }
}
