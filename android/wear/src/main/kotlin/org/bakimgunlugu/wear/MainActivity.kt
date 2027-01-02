package org.bakimgunlugu.wear

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.Text
import java.time.Instant
import kotlinx.coroutines.delay
import org.bakimgunlugu.core.Glance
import org.bakimgunlugu.core.WatchState
import org.bakimgunlugu.core.formatAge
import org.bakimgunlugu.core.formatClock
import org.bakimgunlugu.core.tr

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { WatchScreen(Watch.state) }
    }

    override fun onResume() {
        super.onResume()
        Watch.fetch(applicationContext)
    }
}

@Composable
internal fun WatchScreen(state: WatchState?, clock: () -> Instant = Instant::now) {
    var now by remember { mutableStateOf(clock()) }
    LaunchedEffect(state) {
        while (true) {
            now = clock()
            delay(10_000)
        }
    }
    val muted = Color(color("onSkyMuted"))
    Column(Modifier.fillMaxSize().background(Color.Black).padding(horizontal = 22.dp, vertical = 14.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        if (state == null) {
            Line(tr("Telefonda açın"), 20.sp, Color.White, FontWeight.Bold)
            Line(tr("Bakım Günlüğü'nde Canlı sekmesindeki \"Saatte göster\"i açın."), 14.sp, muted)
            return@Column
        }
        val glance = state.glance(now)
        Column(Modifier.clearAndSetSemantics { contentDescription = listOfNotNull(state.person, glance.spoken).joinToString(", ") }, horizontalAlignment = Alignment.CenterHorizontally) {
            state.person?.let { Line(it, 14.sp, muted) }
            if (glance is Glance.Current) {
                val reading = glance.reading
                val word = reading.shortText.length > 3
                Line(listOfNotNull(reading.shortText, reading.trend?.arrow).joinToString(" "), if (word) 32.sp else 52.sp, Color(valueColor(reading)), FontWeight.Bold)
                Line(reading.rangeText, 14.sp, muted)
                Line("${formatClock(reading.time)} · ${formatAge(reading.ageMinutes(now))}", 16.sp, Color.White)
            } else {
                Line(glance.title, 24.sp, Color.White, FontWeight.Bold)
                Line(glance.detail, 14.sp, muted)
            }
        }
        // Yuvarlak ekranın en altı dardır; tek kısa satır sığar.
        Line(tr("Alarm vermez"), 12.sp, muted)
    }
}

@Composable
private fun Line(text: String, size: TextUnit, color: Color, weight: FontWeight? = null) =
    Text(text, color = color, fontSize = size, lineHeight = size * 1.2f, fontWeight = weight, textAlign = TextAlign.Center)
