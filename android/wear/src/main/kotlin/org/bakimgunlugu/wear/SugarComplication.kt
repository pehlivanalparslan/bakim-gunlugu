package org.bakimgunlugu.wear

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.CountUpTimeReference
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.data.TimeDifferenceComplicationText
import androidx.wear.watchface.complications.data.TimeDifferenceStyle
import androidx.wear.watchface.complications.datasource.ComplicationDataTimeline
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingTimelineComplicationDataSourceService
import androidx.wear.watchface.complications.datasource.TimeInterval
import androidx.wear.watchface.complications.datasource.TimelineEntry
import java.time.Instant
import org.bakimgunlugu.core.Glance
import org.bakimgunlugu.core.GlucoseReading
import org.bakimgunlugu.core.Trend
import org.bakimgunlugu.core.WatchState
import org.bakimgunlugu.core.tr

/**
 * Saat kadranındaki değer. Ölçümün geçerli olduğu süre kadrana baştan verilir: telefon uzaklaşsa veya uygulama hiç çalışmasa da
 * değer 15 dakika sonra kendiliğinden kalkar.
 */
class SugarComplication : SuspendingTimelineComplicationDataSourceService() {
    override fun getPreviewData(type: ComplicationType): ComplicationData? =
        data(this, type, Glance.Current(GlucoseReading(Instant.now(), 112, Trend.FLAT)))

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationDataTimeline? =
        timeline(this, request.complicationType, Watch.state, Instant.now())
}

internal fun timeline(context: Context, type: ComplicationType, state: WatchState?, now: Instant): ComplicationDataTimeline? {
    val glance = (state ?: WatchState(needsApp = true)).glance(now)
    if (glance !is Glance.Current) return data(context, type, glance)?.let { ComplicationDataTimeline(it, emptyList()) }
    // Süre dolunca geçilecek olağan içerik eski ölçümdür; güncel değer yalnız kendi aralığında görünür.
    val stale = data(context, type, Glance.Stale(glance.reading)) ?: return null
    val current = data(context, type, glance) ?: return null
    return ComplicationDataTimeline(stale, listOf(TimelineEntry(TimeInterval(minOf(glance.reading.time, now), glance.reading.staleAt), current)))
}

internal fun data(context: Context, type: ComplicationType, glance: Glance): ComplicationData? {
    val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    val spoken = PlainComplicationText.Builder(glance.spoken).build()
    val reading = (glance as? Glance.Current)?.reading
    val age = reading?.let { TimeDifferenceComplicationText.Builder(TimeDifferenceStyle.SHORT_SINGLE_UNIT, CountUpTimeReference(it.time)) }
    val drop = MonochromaticImage.Builder(Icon.createWithResource(context, R.drawable.ic_drop)).build()
    return when (type) {
        // Yuvarlak alana 7 karakter sığar: değer ve yön üstte, yaşı altında.
        ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(
            PlainComplicationText.Builder(reading?.run { compactText + trend?.arrow.orEmpty() } ?: "—").build(), spoken,
        ).apply { if (age != null) setTitle(age.build()) else setMonochromaticImage(drop) }.setTapAction(open).build()
        ComplicationType.LONG_TEXT -> LongTextComplicationData.Builder(
            if (age != null) age.setText("${glance.title} · ^1").build() else PlainComplicationText.Builder(glance.title).build(), spoken,
        ).apply { if (reading == null) setTitle(PlainComplicationText.Builder(glance.detail).build()) else setMonochromaticImage(drop) }.setTapAction(open).build()
        else -> null
    }
}
