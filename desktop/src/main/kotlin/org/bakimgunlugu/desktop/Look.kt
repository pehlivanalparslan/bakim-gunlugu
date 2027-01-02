package org.bakimgunlugu.desktop

import java.awt.BasicStroke
import java.awt.Color
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.geom.Path2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BaseMultiResolutionImage
import java.awt.image.BufferedImage
import java.time.Duration
import java.time.Instant
import javax.accessibility.AccessibleContext
import javax.accessibility.AccessibleRole
import javax.swing.JComponent
import org.bakimgunlugu.core.Glance
import org.bakimgunlugu.core.GlucoseReading
import org.bakimgunlugu.core.SharedDesigns
import org.bakimgunlugu.core.formatAge
import org.bakimgunlugu.core.formatClock
import org.bakimgunlugu.core.tr

/** design/designs.json içindeki koyu renkler; gösterge masaüstünde her zaman koyudur. */
class Look(private val design: String) {
    fun color(role: String) = Color(SharedDesigns.color(design, role, dark = true))
    val back get() = color("sky")
    val text get() = color("onSky")
    val muted get() = color("onSkyMuted")

    fun level(mgdl: Int, range: IntRange) = color(if (mgdl < 70) "curveUrgent" else if (mgdl < range.first) "curveLow" else if (mgdl > range.last) "curveHigh" else "curve")
}

internal fun font(size: Float, bold: Boolean = false): Font = Font(Font.SANS_SERIF, if (bold) Font.BOLD else Font.PLAIN, 12).deriveFont(size)

internal val Shown.range get() = target?.run { lowMgDl..highMgDl } ?: 70..180

/** Değer, yön, saat ve yaş; [chart] ise son 3 saat de çizilir. Eski değer hiçbir zaman büyük yazılmaz. */
class GlanceView(private val chart: Boolean) : JComponent() {
    var look = Look("")
    var shown = Shown(Glance.NoData)
        set(next) {
            field = next
            // Ekran okuyucu yalnız değişince okur.
            getAccessibleContext().accessibleName = next.spoken
            repaint()
        }

    init { preferredSize = if (chart) Dimension(380, 300) else Dimension(190, 84) }

    override fun getAccessibleContext(): AccessibleContext {
        if (accessibleContext == null) accessibleContext = object : AccessibleJComponent() { override fun getAccessibleRole(): AccessibleRole = AccessibleRole.LABEL }
        return accessibleContext
    }

    override fun paintComponent(graphics: Graphics) {
        val g = graphics.create() as Graphics2D
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        g.color = look.back
        g.fillRect(0, 0, width, height)
        val now = Instant.now()
        val pad = if (chart) 20 else 12
        var y = pad.toFloat()
        fun line(text: String, size: Float, color: Color, bold: Boolean = false) {
            g.font = font(size, bold)
            // Dar pencerede yazı kesilmez, küçülür.
            val wide = g.fontMetrics.stringWidth(text)
            if (wide > width - 2 * pad) g.font = font(size * (width - 2 * pad) / wide, bold)
            g.color = color
            y += g.fontMetrics.ascent
            g.drawString(text, pad.toFloat(), y)
            y += g.fontMetrics.descent
        }
        shown.person?.let { line(it, 12f, look.muted, true) }
        val r = shown.current
        if (r != null) {
            val start = y
            line(r.shortText, if (chart) 54f else 34f, look.text, true)
            val x = pad + g.fontMetrics.stringWidth(r.shortText) + 8f
            g.font = font(if (chart) 30f else 20f, true)
            g.drawString(r.trend?.arrow.orEmpty(), x, start + (y - start) * 0.72f)
            val after = x + g.fontMetrics.stringWidth(r.trend?.arrow.orEmpty()) + 8f
            g.font = font(13f)
            g.color = look.muted
            g.drawString(r.rangeText, after, start + (y - start) * 0.72f)
            line("${formatClock(r.time)} · ${formatAge(r.ageMinutes(now))}", 13f, look.text)
        } else {
            line(shown.title, if (chart) 26f else 18f, look.text, true)
            line(shown.detail, 13f, look.muted)
        }
        if (chart) {
            shown.problem?.let { line(it, 12f, look.color("curveHigh")) }
            if (shown.readings.size > 1) drawChart(g, now, pad, y.toInt() + 12)
        }
        g.dispose()
    }

    /** Eksen her yerdeki gibi 0–400'dür; aralık bandı, 5 dakikalık noktalar ve aralarındaki çizgi. */
    private fun drawChart(g: Graphics2D, now: Instant, left: Int, top: Int) {
        val right = width - 44
        val bottom = height - 34
        if (bottom - top < 40) return
        val span = Duration.ofHours(3).toMillis().toDouble()
        fun x(t: Instant) = right - Duration.between(t, now).toMillis() / span * (right - left)
        fun y(v: Int) = bottom - v.coerceIn(0, 400) / 400.0 * (bottom - top)
        val range = shown.range
        g.color = look.color("ridge")
        g.fill(RoundRectangle2D.Double(left.toDouble(), y(range.last), (right - left).toDouble(), y(range.first) - y(range.last), 8.0, 8.0))
        g.font = font(10f)
        g.color = look.muted
        for (v in listOf(0, range.first, range.last, 300, 400)) g.drawString("$v", right + 8f, (y(v) + 4).toFloat())
        for (back in 0L..2L) {
            val hour = Instant.ofEpochSecond(now.epochSecond / 3600 * 3600 - back * 3600)
            if (x(hour) in left + 14.0..right - 14.0) formatClock(hour).let { g.drawString(it, (x(hour) - g.fontMetrics.stringWidth(it) / 2).toFloat(), bottom + 20f) }
        }
        val line = Path2D.Double()
        var before: GlucoseReading? = null
        for (r in shown.readings) {
            // 11 dakikadan uzun boşluk birleştirilmez; eksik veri uydurulmaz.
            if (before == null || Duration.between(before.time, r.time) > Duration.ofMinutes(11)) line.moveTo(x(r.time), y(r.mgdl)) else line.lineTo(x(r.time), y(r.mgdl))
            before = r
        }
        g.color = look.color("curve")
        g.stroke = BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        g.draw(line)
        for (r in shown.readings) {
            g.color = look.level(r.mgdl, range)
            g.fill(Ellipse2D.Double(x(r.time) - 2.6, y(r.mgdl) - 2.6, 5.2, 5.2))
        }
    }
}

/** Mac menü çubuğundaki yazı: değer ve ok. Siyah çizilir; macOS açık veya koyu çubuğa göre rengini kendisi verir. */
internal fun menuBarImage(shown: Shown): BaseMultiResolutionImage {
    val text = trayText(shown)
    fun at(scale: Int): BufferedImage {
        val font = font(14f * scale, true)
        val measure = BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).createGraphics().run { getFontMetrics(font) }
        return BufferedImage(measure.stringWidth(text) + 4 * scale, 22 * scale, BufferedImage.TYPE_INT_ARGB).also { image ->
            image.createGraphics().run {
                setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
                this.font = font
                color = Color.BLACK
                drawString(text, 2 * scale, (22 * scale + measure.ascent - measure.descent) / 2)
                dispose()
            }
        }
    }
    return BaseMultiResolutionImage(at(1), at(2))
}

/** Windows sistem tepsisi: kare alana yalnız sayı sığar; yön ve yaş ipucunda ve pencerededir. */
internal fun trayImage(shown: Shown, look: Look, size: Int): BufferedImage {
    val reading = shown.current
    val text = reading?.compactText ?: if (shown.hidden) "•" else "—"
    return BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB).also { image ->
        image.createGraphics().run {
            setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            color = if (reading != null && reading.mgdl < 70) look.color("lowCard") else look.color("ground")
            fillRoundRect(0, 0, size, size, size / 4, size / 4)
            font = font(size.toFloat(), true).let { it.deriveFont(minOf(size * 0.8f, size * size * 0.94f / getFontMetrics(it).stringWidth(text))) }
            color = Color.WHITE
            drawString(text, (size - fontMetrics.stringWidth(text)) / 2, (size + fontMetrics.ascent - fontMetrics.descent) / 2)
            dispose()
        }
    }
}

/** Pencerelerin simgesi: aralık bandı ve üstünde bir ölçüm. */
internal fun appIcon(look: Look): BufferedImage = BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB).also { image ->
    image.createGraphics().run {
        setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        color = look.back
        fillRoundRect(0, 0, 64, 64, 16, 16)
        color = look.color("ridge")
        fillRect(0, 26, 64, 18)
        color = look.color("curve")
        fillOval(22, 22, 20, 20)
        dispose()
    }
}

internal fun trayText(shown: Shown): String =
    if (shown.hidden) "•••" else shown.current?.run { listOfNotNull(compactText, trend?.arrow).joinToString(" ") } ?: "—"

/** Simgenin ipucu ve menünün ilk satırı. */
internal fun tip(shown: Shown, now: Instant = Instant.now()): String {
    if (shown.hidden) return shown.title
    val text = shown.current?.let { "${shown.title} · ${formatAge(it.ageMinutes(now))}" }
        ?: if (shown.glance == Glance.NeedsApp) shown.title else "${shown.title}. ${shown.detail}"
    return listOfNotNull(shown.person, text).joinToString(": ")
}
