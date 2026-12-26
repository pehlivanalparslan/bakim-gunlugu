package org.bakimgunlugu.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.ExecutionException
import kotlin.math.abs
import kotlin.math.hypot
import org.bakimgunlugu.core.LabelReading
import org.bakimgunlugu.core.LabelWord

/** Etiketin fotoğrafı ve üstünde okunan sözcükler. */
class LabelPhoto(val words: List<LabelWord>, private val image: Bitmap) {
    /** Başlıktan karbonhidrat satırına kadar olan bölüm; satır bulunmadıysa fotoğrafın tamamı. */
    fun strip(reading: LabelReading?): Bitmap {
        val top = reading?.top?.toInt()?.coerceIn(0, image.height - 1) ?: 0
        val bottom = reading?.bottom?.toInt()?.coerceIn(top + 1, image.height) ?: image.height
        val left = reading?.left?.toInt()?.coerceIn(0, image.width - 1) ?: 0
        val right = reading?.right?.toInt()?.coerceIn(left + 1, image.width) ?: image.width
        return Bitmap.createBitmap(image, left, top, right - left, bottom - top)
    }

    companion object {
        /** Küçük yazı seçilsin diye öğün fotoğrafından büyük okunur. Fotoğraf telefondan çıkmaz. Açılamazsa null. */
        fun read(context: Context, uri: Uri): LabelPhoto? {
            val image = openPhoto(context, uri, 2400) ?: return null
            return TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).use { reader ->
                fun words(bitmap: Bitmap) = Tasks.await(reader.process(InputImage.fromBitmap(bitmap, 0))).textBlocks.flatMap { it.lines }.flatMap { it.elements }.mapNotNull { e ->
                    e.cornerPoints?.takeIf { it.size == 4 }?.let { (a, b, c, d) ->
                        LabelWord(e.text, (a.x + d.x) / 2.0, (a.y + d.y) / 2.0, (b.x + c.x) / 2.0, (b.y + c.y) / 2.0, hypot((d.x - a.x).toDouble(), (d.y - a.y).toDouble()))
                    }
                }
                try {
                    val words = words(image)
                    val turn = quarterTurns(words)
                    if (turn == 0) LabelPhoto(words, image)
                    else Bitmap.createBitmap(image, 0, 0, image.width, image.height, Matrix().apply { postRotate(-90f * turn) }, true).let { LabelPhoto(words(it), it) }
                } catch (e: ExecutionException) {
                    if (e.cause is MlKitException) null else throw e
                }
            }
        }
    }
}

/** Masadaki pakete yukarıdan bakan telefon fotoğrafın yönünü bilemez; yazının yönü çeyrek dönüş olarak bulunur (saat yönünde). */
internal fun quarterTurns(words: List<LabelWord>): Int {
    val x = words.sumOf { it.x1 - it.x0 }
    val y = words.sumOf { it.y1 - it.y0 }
    return if (abs(x) >= abs(y)) (if (x < 0) 2 else 0) else if (y > 0) 1 else 3
}
