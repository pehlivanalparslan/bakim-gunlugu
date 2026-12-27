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
    val minus = icon("M5 12h14", 2.2f)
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
    val circle = icon("M12 4a8 8 0 1 0 0 16a8 8 0 0 0 0-16z")
    val diamond = icon("M12 4l8 8-8 8-8-8z")

    val exercise = icon("M4 9v6M7 7v10M17 7v10M20 9v6M7 12h10")
    val hypo = icon("M12 4v13M6.5 11.5L12 17l5.5-5.5M5 20.5h14")
    val ketone = icon("M9 3h6M10 3v6l-5 9a2 2 0 0 0 1.8 3h10.4a2 2 0 0 0 1.8-3l-5-9V3M7.5 15h9")
    val medicine = icon("M10.5 20.5a4.95 4.95 0 0 1-7-7l10-10a4.95 4.95 0 0 1 7 7zM8.5 8.5l7 7")
    val change = icon("M4 12a8 8 0 0 1 14-5.3L20 9M20 4v5h-5M20 12a8 8 0 0 1-14 5.3L4 15M4 20v-5h5")
    val sleep = icon("M20 14.5A8.5 8.5 0 0 1 9.5 4 8.5 8.5 0 1 0 20 14.5z")
    val weight = icon("M5 5h14v15H5zM8.5 11a5 5 0 0 1 7 0M12 11l1.5-2.5")
    val pressure = icon("M12 20s-8-4.8-8-10.4A4.4 4.4 0 0 1 12 7a4.4 4.4 0 0 1 8 2.6C20 15.2 12 20 12 20z")
    val lab = icon("M8 3h8M9.5 3v14.5a2.5 2.5 0 0 0 5 0V3M9.5 12h5")
    val note = icon("M5 4h14v16H5zM8.5 9h7M8.5 13h7M8.5 17h4")

    val mic = icon("M12 15a3.5 3.5 0 0 0 3.5-3.5v-5a3.5 3.5 0 0 0-7 0v5A3.5 3.5 0 0 0 12 15zM5.5 11.5a6.5 6.5 0 0 0 13 0M12 18v3")
    val settings = icon("M4 7h9M17 7h3M4 17h3M11 17h9M15 4.5a2.5 2.5 0 1 0 0 5 2.5 2.5 0 0 0 0-5zM9 14.5a2.5 2.5 0 1 0 0 5 2.5 2.5 0 0 0 0-5z")

    private fun icon(path: String, width: Float = 1.8f) = ImageVector.Builder(
        defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f,
    ).addPath(
        addPathNodes(path), stroke = SolidColor(Color.Black), strokeLineWidth = width,
        strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
    ).build()
}
