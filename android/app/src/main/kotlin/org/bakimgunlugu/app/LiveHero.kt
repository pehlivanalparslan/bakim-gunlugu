@file:OptIn(ExperimentalLayoutApi::class)

package org.bakimgunlugu.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import org.bakimgunlugu.core.DIAL_HOURS
import org.bakimgunlugu.core.Design
import org.bakimgunlugu.core.GlucoseReading
import org.bakimgunlugu.core.LiveFact
import org.bakimgunlugu.core.LiveTone
import org.bakimgunlugu.core.Trend
import org.bakimgunlugu.core.dialCurve
import org.bakimgunlugu.core.formatAge
import org.bakimgunlugu.core.formatClock
import org.bakimgunlugu.core.liveCurve
import org.bakimgunlugu.core.liveHours
import org.bakimgunlugu.core.liveTitle
import org.bakimgunlugu.core.tr

/** Üst bölümün duruma göre renkleri. Durum her zaman metinle de yazılır. */
internal class LiveColors(val back: Color, val front: Color, val muted: Color, val ground: Color, val onGround: Color, val onGroundMuted: Color, val ring: Color)

@Composable
private fun colors(tone: LiveTone) = when (tone) {
    LiveTone.CURRENT, LiveTone.EMPTY -> LiveColors(Tint.sky, Tint.onSky, Tint.onSkyMuted, Tint.ground, Tint.onGround, Tint.onGroundMuted, Tint.ridge)
    LiveTone.LOW -> LiveColors(Tint.lowCard, Tint.onLow, Tint.onLow, Tint.lowDeep, Tint.onLow, Tint.onLow, Tint.onLow.copy(alpha = 0.22f))
    LiveTone.STALE -> LiveColors(Tint.staleCard, Tint.onStale, Tint.onStale, Tint.onStale, Tint.staleCard, Tint.staleCard, Tint.staleCard.copy(alpha = 0.3f))
}

/** Canlı ekranın üst bölümündeki bilgi; üç tasarımda aynıdır. */
internal class LiveInfo(
    val source: String, val readings: List<GlucoseReading>, val facts: List<LiveFact>,
    /** Ölçüm yokken değerin yerinde yazan metin. */
    val missing: String,
    val now: Instant,
    /** Kayıt ekleyemeyen kişide null. Seçim yapılmadıysa bütün türler açılır. */
    val add: ((Adding?) -> Unit)?,
    /** Doz bölümü kişiyle paylaşılmıyorsa veya günlük yoksa null. */
    val ask: (() -> Unit)?,
    val refresh: () -> Unit,
) {
    val last get() = readings.lastOrNull()
    val tone get() = LiveTone.of(last, now)
}

private val noAlarm get() = tr("Alarm vermez; sensörün kendi uygulamasını açık tutun.")
private val Wide = Modifier.widthIn(max = 600.dp).fillMaxWidth()

@Composable
internal fun LiveHero(info: LiveInfo) {
    val c = colors(info.tone)
    TopColor(c.back)
    Column(Modifier.fillMaxWidth().background(c.back), horizontalAlignment = Alignment.CenterHorizontally) {
        when (AppDesign.current) {
            Design.UFUK -> Ufuk(info, c)
            Design.KADRAN -> Kadran(info, c)
            Design.DAMLA -> Damla(info, c)
        }
    }
}

@Composable
private fun Header(info: LiveInfo, c: LiveColors) = Row(Modifier.fillMaxWidth().padding(top = 8.dp), gap, Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
        Heading(tr("Canlı şeker"), color = c.front)
        // Hesap birden çok kişiyi takip edebilir; değerin kime ait olduğu hep görünür.
        Text(info.source, color = c.front, style = Type.bodyStrong)
    }
    SquareButton(Icons.refresh, tr("Yenile"), onClick = info.refresh)
}

@Composable
private fun Missing(info: LiveInfo, c: LiveColors) = Text(info.missing, Modifier.padding(vertical = 24.dp), c.front, style = Type.question)

/** Eski ölçümün nedeni, her tasarımda değerin hemen altında. */
@Composable
private fun Stale(info: LiveInfo) {
    val last = info.last
    if (last != null && info.tone == LiveTone.STALE) Notice { NoticeText(staleText(last, info.now)) }
}

@Composable
private fun AskButton(info: LiveInfo, back: Color, front: Color) {
    val ask = info.ask ?: return
    Box(
        Modifier.fillMaxWidth().clip(ButtonShape).background(back).outlined(ButtonShape).clickable(role = Role.Button, onClick = ask).heightIn(min = tall(56)).padding(horizontal = 16.dp, vertical = 8.dp),
        Alignment.Center,
    ) { Text(tr("Şimdi ne yapmalı?"), color = front, style = Type.section, textAlign = TextAlign.Center) }
}

@Composable
private fun Note(text: String, color: Color, align: TextAlign = TextAlign.Start) = Text(text, Modifier.fillMaxWidth(), color, style = Type.style(13), textAlign = align)

/** Çok hızlı değişimde ok iki uçludur. */
@Composable
private fun Arrow(trend: Trend, size: Dp, color: Color) =
    Icon(if (trend == Trend.DOUBLE_UP || trend == Trend.DOUBLE_DOWN) Icons.rightDouble else Icons.right, null, Modifier.size(size).rotate(trend.angle), color)

/** Üç nokta 5'er dakikadır ve süre geçtikçe boşalır; yaş ve saat yanında yazar. */
@Composable
private fun AgeLine(reading: GlucoseReading, now: Instant, c: LiveColors, across: Arrangement.Horizontal = Arrangement.Start) {
    val age = reading.ageMinutes(now)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp, if (across == Arrangement.Center) Alignment.CenterHorizontally else Alignment.Start), itemVerticalAlignment = Alignment.CenterVertically) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val full = if (reading.isStale(now)) 0 else (3 - (age / 5).toInt()).coerceAtLeast(1)
            repeat(3) { Box(Modifier.size(9.dp).clip(CircleShape).background(if (it < full) c.front else Color.Transparent).border(2.dp, c.front, CircleShape)) }
        }
        Text(formatAge(age), color = c.front, style = Type.bodyStrong)
        Text(tr("Ölçüm {0}", formatClock(reading.time)), color = c.muted)
    }
}

/** Büyük değer, yönü ve yaşı. Eski ölçüm küçülür ve yön oku kalkar. */
@Composable
private fun LatestValue(reading: GlucoseReading, now: Instant, c: LiveColors, modifier: Modifier = Modifier) {
    val stale = reading.isStale(now)
    val small = stale || reading.mgdl !in 40..400
    val style = if (small) Type.liveStale else Type.live
    Column(modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(6.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), itemVerticalAlignment = Alignment.Bottom) {
            // Büyük yazı ayarında değer ekrana sığacak kadar küçülür, kesilmez.
            Text(reading.shortText, color = c.front, style = style, maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(32.sp, style.fontSize, 2.sp))
            Column(Modifier.padding(bottom = if (small) 8.dp else 16.dp), Arrangement.spacedBy(4.dp)) {
                if (!stale) reading.trend?.let { Arrow(it, 40.dp, c.front) }
                Text(reading.rangeText, color = c.front, style = Type.style(16, 600))
            }
        }
        Text(liveTitle(reading, now), color = c.front, style = Type.question)
        AgeLine(reading, now, c)
    }
}

// Ufuk

private const val WINDOW = 6
private const val ROOM = 0.9

@Composable
private fun Ufuk(info: LiveInfo, c: LiveColors) {
    val last = info.last
    Box(Wide.padding(horizontal = 20.dp)) {
        if (info.tone == LiveTone.CURRENT && !largeText()) {
            val sun = Modifier.align(Alignment.TopEnd).padding(top = 84.dp).size(76.dp).clip(CircleShape).background(Tint.sun)
            // Koyu temada güneşin yerinde ay durur.
            Box(sun) { if (isSystemInDarkTheme()) Box(Modifier.offset((-22).dp, (-10).dp).size(70.dp).background(c.back, CircleShape)) }
        }
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            Header(info, c)
            if (last == null) Missing(info, c) else LatestValue(last, info.now, c)
            Stale(info)
        }
    }
    val curve = liveCurve(info.readings, WINDOW, info.now)
    if (curve.isNotEmpty()) {
        val range = 30.0..curve.top()
        Box(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Terrain(curve.map { it.copy(x = it.x * ROOM) }, Modifier.height(210.dp), range, marksLatest = info.tone != LiveTone.STALE, ground = c.ground, limit = c.front)
            for (value in listOf(180, 70)) {
                // Üst sınırın sayısı çizginin üstünde, alt sınırınki eğrinin zemininde kalır.
                Text("$value", Modifier.align(Alignment.TopEnd).offset(y = 210.dp * level(value.toDouble(), range) - 19.dp).padding(end = 6.dp).clearAndSetSemantics {}, c.front, style = Type.style(13, 600).capped())
            }
        }
    }
    Column(Modifier.fillMaxWidth().background(c.ground).padding(top = 8.dp, bottom = 20.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
        if (curve.isNotEmpty()) HourLabels(hours(WINDOW, 2, info.now, ROOM), c.onGroundMuted)
        Column(Wide.padding(horizontal = 20.dp), Arrangement.spacedBy(16.dp)) {
            if (info.facts.isNotEmpty()) FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Arrangement.spacedBy(10.dp), maxItemsInEachRow = if (largeText()) 1 else 2) {
                info.facts.forEach {
                    Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                        Text(it.value, color = c.onGround, style = Type.question)
                        Text(it.name, color = c.onGroundMuted, style = Type.secondary)
                    }
                }
            }
            val usual = info.tone == LiveTone.CURRENT
            AskButton(info, if (usual) Tint.groundButton else c.onGround, if (usual) Tint.onGround else c.ground)
            Note(tr("Noktalı çizgiler 70 ve 180 mg/dL genel sınırlarıdır, kişisel hedef değildir. {0}", noAlarm), c.onGroundMuted)
        }
    }
}

/** "Şimdi" ile çakışacak ve kenarda kesilecek saat yazılmaz. */
private fun hours(hours: Int, every: Int, now: Instant, scale: Double) =
    liveHours(hours, every, now).filter { it.first in 0.06..0.86 }.map { it.first * scale to it.second } + (scale to tr("Şimdi"))

// Kadran

@Composable
private fun Kadran(info: LiveInfo, c: LiveColors) {
    val last = info.last
    Column(Wide.padding(horizontal = 20.dp).padding(bottom = 20.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
        Header(info, c)
        if (last == null) Missing(info, c) else Column(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
            LiveDial(info, last, c)
            Text(liveTitle(last, info.now), color = c.front, style = Type.question, textAlign = TextAlign.Center)
            AgeLine(last, info.now, c, Arrangement.Center)
        }
        Stale(info)
        info.facts.forEach { Text("${it.name}: ${it.value}", color = c.muted, style = Type.bodyStrong, textAlign = TextAlign.Center) }
    }
    Column(
        Modifier.fillMaxWidth().background(Tint.surface, RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)).padding(16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally,
    ) {
        Column(Wide, Arrangement.spacedBy(14.dp)) {
            info.add?.let { add ->
                FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp), maxItemsInEachRow = if (largeText()) 2 else 4) {
                    listOf(Adding.MEAL, Adding.INSULIN, Adding.FINGERSTICK, null).forEach { kind ->
                        Column(
                            Modifier.weight(1f).clip(ControlShape).background(Tint.accentSoft).outlined(ControlShape).clickable(role = Role.Button) { add(kind) }.heightIn(min = tall(84)).padding(4.dp),
                            Arrangement.spacedBy(8.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
                        ) {
                            Icon(kind?.icon ?: Icons.plus, null, Modifier.size(28.dp), Tint.accent)
                            Text(kind?.title ?: tr("Diğer"), color = Tint.text, style = Type.label.capped(1.6f), maxLines = 1)
                        }
                    }
                }
            }
            AskButton(info, Tint.accent, Tint.onAccent)
            Note(tr("İç halka 70–180 mg/dL genel aralığıdır, kişisel hedef değildir. Kadran son {0} saati çizer. {1}", DIAL_HOURS, noAlarm), Tint.muted, TextAlign.Center)
        }
    }
}

@Composable
private fun LiveDial(info: LiveInfo, last: GlucoseReading, c: LiveColors) {
    val stale = info.tone == LiveTone.STALE
    DialFace(c.front, Modifier.widthIn(max = 340.dp).fillMaxWidth()) {
        Dial(dialCurve(info.readings, info.now), Modifier.fillMaxWidth(), marksLatest = !stale, face = c.ground, ring = c.ring)
        Column(Modifier.fillMaxWidth(0.42f), horizontalAlignment = Alignment.CenterHorizontally) {
            val front = if (stale) c.onGroundMuted else c.onGround
            val style = Type.style(if (stale) 56 else 88, 600, 1.0, number = true).capped()
            Text(last.shortText, color = front, style = style, maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(16.sp, style.fontSize, 1.sp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!stale) last.trend?.let { Arrow(it, 22.dp, front) }
                Text(last.rangeText, color = front, style = Type.style(15, 600).capped(1.1f), textAlign = TextAlign.Center)
            }
        }
    }
}

/** Kadran ve çevresindeki dört saat. */
@Composable
internal fun DialFace(color: Color, modifier: Modifier, content: @Composable () -> Unit) = Box(modifier, Alignment.Center) {
    @Composable
    fun Hour(text: String, at: Alignment) = Text(text, Modifier.align(at).clearAndSetSemantics {}, color, style = Type.style(15, 600).capped())
    Hour("12", Alignment.TopCenter)
    Hour("18", Alignment.CenterEnd)
    Hour("00", Alignment.BottomCenter)
    Hour("06", Alignment.CenterStart)
    Box(Modifier.padding(24.dp), Alignment.Center) { content() }
}

// Damla

@Composable
private fun ColumnScope.Damla(info: LiveInfo, c: LiveColors) {
    val last = info.last
    Column(Wide.padding(horizontal = 20.dp).padding(bottom = 18.dp), Arrangement.spacedBy(12.dp)) {
        Header(info, c)
        if (last == null) Missing(info, c) else Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LatestValue(last, info.now, c, Modifier.weight(1f))
            if (!largeText()) {
                val calm = info.tone == LiveTone.CURRENT
                val mood = when (info.tone) { LiveTone.CURRENT -> Mood.CALM; LiveTone.LOW -> Mood.ALERT; else -> Mood.UNKNOWN }
                val fill = if (calm) Tint.accent else c.front
                DropCharacter(Modifier.padding(bottom = 6.dp).size(88.dp, 106.dp), mood, fill, if (calm) Tint.onAccent else c.back, fill)
            }
        }
        Stale(info)
        val curve = liveCurve(info.readings, 3, info.now)
        if (curve.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            DotCurve(curve, Modifier.height(110.dp), 50.0..curve.top(200.0, 10), marksLatest = info.tone != LiveTone.STALE, band = if (info.tone == LiveTone.STALE) Color.White.copy(alpha = 0.35f) else c.ring, line = c.front)
            HourLabels(hours(3, 1, info.now, 1.0), c.front)
        }
        Note(tr("Açık renkli bant 70–180 mg/dL genel aralığıdır, kişisel hedef değildir. {0}", noAlarm), c.front)
    }
    var over = c.back
    info.facts.forEachIndexed { i, fact ->
        val color = if (i == 0) Tint.blockB else Tint.blockC
        Block(color, over) {
            Row(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                if (fact.meal) IconBox(Icons.meal, Tint.meal, Tint.mealSoft) else IconBox(Icons.drop, Tint.insulin, Tint.insulinSoft)
                Column {
                    Text(fact.value, color = Tint.text, style = Type.title)
                    Text(fact.name, color = Tint.text)
                }
            }
        }
        over = color
    }
    if (info.ask != null) Block(Tint.blockD, over) { AskButton(info, Tint.accent, Tint.onAccent) }
}

/** Üst üste duran renkli kat; köşelerin arkasında önceki katın rengi görünür. */
@Composable
private fun Block(color: Color, over: Color, content: @Composable () -> Unit) = Box(
    Modifier.fillMaxWidth().background(over).background(color, LayerShape).padding(horizontal = 20.dp, vertical = 16.dp), Alignment.Center,
) { Box(Wide) { content() } }

internal val LayerShape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)
