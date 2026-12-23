package org.bakimgunlugu.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Tasarımın 24×24 çizgi simgeleri; rengi kullanıldığı yer verir. */
internal object Icons {
    val live = icon("M3 12h4l3-7 4 14 3-7h4")
    val list = icon("M5 4h14v16H5zM9 9h6M9 13h6")
    val report = icon("M5 20V11M12 20V4M19 20v-6")
    val care = icon("M9 4h6v5h5v6h-5v5H9v-5H4V9h5z")
    val phone = icon("M6 3.5h3l1.5 4-2 1.5a11 11 0 0 0 6.5 6.5l1.5-2 4 1.5v3a2 2 0 0 1-2.2 2A16.5 16.5 0 0 1 4 5.7a2 2 0 0 1 2-2.2z")
    val plus = icon("M12 5v14M5 12h14", 2.2f)
    val back = icon("M15 5l-7 7 7 7")
    val forward = icon("M9 5l7 7-7 7")
    val refresh = icon("M20 11a8 8 0 1 0-2.3 6.3M20 5v6h-6")
    val drop = icon("M12 3.5s6 6.4 6 10.6a6 6 0 0 1-12 0C6 9.9 12 3.5 12 3.5z")
    val meal = icon("M7 3v7M4.5 3v4.5a2.5 2.5 0 0 0 5 0V3M7 10v11M17 21V3c-2.5 1.5-3.5 4.5-3.5 8.5H17")
    val warning = icon("M12 4l9 16H3zM12 10v4M12 17v0.2")
    val lock = icon("M6 11h12v9H6zM8.5 11V8a3.5 3.5 0 0 1 7 0v3")
    val right = icon("M4 12h16M13 5l7 7-7 7", 2.4f)
    /** Çok hızlı değişimde ok iki uçludur. */
    val rightDouble = icon("M4 12h16M14 6l6 6-6 6M8 6l6 6-6 6", 2.4f)
    val camera = icon("M4 8h3.5l1.5-2.5h6L16.5 8H20v11H4zM12 16.5a3.5 3.5 0 1 0 0-7 3.5 3.5 0 0 0 0 7z")
    val close = icon("M6 6l12 12M18 6L6 18")
    val link = icon("M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1-1")
    val check = icon("M5 12.5l4.5 4.5L19 7.5", 3f)
    val diamond = icon("M12 4l8 8-8 8-8-8z")

    private fun icon(path: String, width: Float = 1.8f) = ImageVector.Builder(
        defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f,
    ).addPath(
        addPathNodes(path), stroke = SolidColor(Color.Black), strokeLineWidth = width,
        strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
    ).build()
}
