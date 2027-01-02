package org.bakimgunlugu.wear

import android.content.Context
import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.DimensionBuilders.sp
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.LayoutElementBuilders.FONT_WEIGHT_BOLD
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import java.time.Instant
import org.bakimgunlugu.core.Glance
import org.bakimgunlugu.core.WatchState
import org.bakimgunlugu.core.formatClock
import org.bakimgunlugu.core.tr

private const val RESOURCES = "1"

/** Kutucuk: saat kadranından kaydırınca açılan tek bakışlık ekran. */
class SugarTile : TileService() {
    override fun onTileRequest(request: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> =
        ready(tile(this, Watch.state, Instant.now()))

    override fun onTileResourcesRequest(request: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> =
        ready(ResourceBuilders.Resources.Builder().setVersion(RESOURCES).build())

    private fun <T> ready(value: T): ListenableFuture<T> = CallbackToFutureAdapter.getFuture { it.set(value) }
}

/** Güncel değer yalnız 15 dakikalık aralığında görünür; sonrasını saat, uygulamaya sormadan "Güncel değil"e çevirir. */
internal fun tile(context: Context, state: WatchState?, now: Instant): TileBuilders.Tile {
    val glance = (state ?: WatchState(needsApp = true)).glance(now)
    val timeline = TimelineBuilders.Timeline.Builder()
    if (glance is Glance.Current) {
        timeline.addTimelineEntry(entry(context, state, glance, TimelineBuilders.TimeInterval.Builder().setEndMillis(glance.reading.staleAt.toEpochMilli()).build()))
        timeline.addTimelineEntry(entry(context, state, Glance.Stale(glance.reading), TimelineBuilders.TimeInterval.Builder().setStartMillis(glance.reading.staleAt.toEpochMilli()).build()))
    } else timeline.addTimelineEntry(entry(context, state, glance, null))
    return TileBuilders.Tile.Builder().setResourcesVersion(RESOURCES).setTileTimeline(timeline.build()).build()
}

private fun entry(context: Context, state: WatchState?, glance: Glance, validity: TimelineBuilders.TimeInterval?) =
    TimelineBuilders.TimelineEntry.Builder()
        .setLayout(LayoutElementBuilders.Layout.Builder().setRoot(layout(context, state, glance)).build())
        .apply { validity?.let(::setValidity) }.build()

private fun layout(context: Context, state: WatchState?, glance: Glance): LayoutElement {
    val column = LayoutElementBuilders.Column.Builder()
    state?.person?.let { column.addContent(text(it, 14f, color("onSkyMuted"))) }
    if (glance is Glance.Current) {
        val reading = glance.reading
        column.addContent(text(listOfNotNull(reading.shortText, reading.trend?.arrow).joinToString(" "), if (reading.shortText.length > 3) 32f else 48f, valueColor(reading), bold = true))
            .addContent(text(reading.rangeText, 14f, color("onSkyMuted")))
            .addContent(text(tr("Ölçüm {0}", formatClock(reading.time)), 16f, color("onSky")))
    } else {
        column.addContent(text(glance.title, 22f, color("onSky"), bold = true)).addContent(text(glance.detail, 14f, color("onSkyMuted")))
    }
    return LayoutElementBuilders.Box.Builder().setWidth(expand()).setHeight(expand())
        .setModifiers(
            ModifiersBuilders.Modifiers.Builder()
                .setPadding(ModifiersBuilders.Padding.Builder().setAll(dp(18f)).build())
                .setSemantics(ModifiersBuilders.Semantics.Builder().setContentDescription(listOfNotNull(state?.person, glance.spoken).joinToString(", ")).build())
                .setClickable(
                    ModifiersBuilders.Clickable.Builder().setId("open").setOnClick(
                        ActionBuilders.LaunchAction.Builder().setAndroidActivity(
                            ActionBuilders.AndroidActivity.Builder().setPackageName(context.packageName).setClassName(MainActivity::class.java.name).build(),
                        ).build(),
                    ).build(),
                ).build(),
        ).addContent(column.build()).build()
}

private fun text(value: String, size: Float, color: Int, bold: Boolean = false): LayoutElement =
    LayoutElementBuilders.Text.Builder().setText(value).setMaxLines(2).setFontStyle(
        LayoutElementBuilders.FontStyle.Builder().setSize(sp(size)).setColor(argb(color)).apply { if (bold) setWeight(FONT_WEIGHT_BOLD) }.build(),
    ).build()
