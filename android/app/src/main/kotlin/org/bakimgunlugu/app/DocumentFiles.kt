package org.bakimgunlugu.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.math.max
import org.bakimgunlugu.core.InvalidEntry
import org.bakimgunlugu.core.JPEG
import org.bakimgunlugu.core.MAX_FILES
import org.bakimgunlugu.core.MAX_FILE_BYTES
import org.bakimgunlugu.core.NewFile
import org.bakimgunlugu.core.PDF
import org.bakimgunlugu.core.tr

/** Belgedeki küçük yazı okunabilsin diye öğün fotoğrafından büyük tutulur. */
private const val DOCUMENT_EDGE = 2400

/**
 * Paylaşma isteğindeki dosyalar. Yalnız başka uygulamanın content:// adresi kabul edilir: file:// veya bu uygulamanın kendi
 * adresi, kötü niyetli bir uygulamanın buradaki özel dosyaları belge gibi yükletmesine yarardı.
 */
internal fun sharedDocuments(intent: Intent?, ownPackage: String): List<Uri> {
    val uris = when (intent?.action) {
        Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        else -> emptyList()
    }
    return uris.filter { it.scheme == "content" && it.authority?.substringAfterLast('@')?.startsWith(ownPackage) == false }.take(MAX_FILES + 1)
}

/** PDF'i olduğu gibi, fotoğrafı konum bilgisi silinmiş JPEG olarak okur. */
internal fun readDocument(context: Context, uri: Uri): NewFile {
    val name = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    } catch (_: RuntimeException) { null } ?: tr("Dosya")
    val start = head(context, uri)
    if (start.decodeToString() != "%PDF-") {
        val jpeg = smallJpeg(context, uri, DOCUMENT_EDGE) ?: throw InvalidEntry(tr("{0} açılamadı. PDF veya fotoğraf seçin.", name))
        return NewFile(name, JPEG, jpeg)
    }
    val bytes = try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            // Sınırdan fazlası belleğe alınmaz.
            val out = ByteArrayOutputStream()
            val part = ByteArray(64 * 1024)
            while (out.size() <= MAX_FILE_BYTES) {
                val count = input.read(part)
                if (count < 0) break
                out.write(part, 0, count)
            }
            out.toByteArray()
        }
    } catch (_: IOException) { null } catch (_: SecurityException) { null }
    return NewFile(name, PDF, bytes ?: throw InvalidEntry(tr("{0} açılamadı.", name)))
}

private fun head(context: Context, uri: Uri): ByteArray = try {
    context.contentResolver.openInputStream(uri)?.use { input -> ByteArray(5).let { it.copyOf(max(0, input.read(it))) } } ?: ByteArray(0)
} catch (_: IOException) { ByteArray(0) } catch (_: SecurityException) { ByteArray(0) }

private fun folder(context: Context) = File(context.cacheDir, "document")

/** Açmak için yazılmış geçici belgeleri siler. */
internal fun clearOpenedDocuments(context: Context) { folder(context).deleteRecursively() }

/** Belgeyi başka uygulamada açmak için geçici olarak yazar; yalnız kullanıcının seçtiği uygulama okuyabilir. */
internal fun openElsewhere(context: Context, file: OpenedFile) {
    clearOpenedDocuments(context)
    val copy = File(folder(context).apply { mkdirs() }, if (file.type == PDF) "belge.pdf" else "belge.jpg").apply { writeBytes(file.bytes) }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.photo", copy)
    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(uri, file.type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
}

/** Belgenin sayfaları. Aynı anda tek sayfa çizilir. */
internal class Pages(context: Context, private val file: OpenedFile) : AutoCloseable {
    private val pdf = if (file.type != PDF) null else {
        val copy = File.createTempFile("belge", null, context.cacheDir)
        try {
            copy.writeBytes(file.bytes)
            PdfRenderer(ParcelFileDescriptor.open(copy, ParcelFileDescriptor.MODE_READ_ONLY))
        } finally {
            // Açık dosya silinse de okunur; şifresiz kopya telefonda kalmaz.
            copy.delete()
        }
    }
    val count = pdf?.pageCount ?: 1
    private var closed = false

    @Synchronized
    fun draw(index: Int, width: Int): Bitmap? {
        if (closed) return null
        if (pdf == null) return BitmapFactory.decodeByteArray(file.bytes, 0, file.bytes.size)
        pdf.openPage(index).use { page ->
            val bitmap = Bitmap.createBitmap(width, max(1, width * page.height / page.width), Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            return bitmap
        }
    }

    @Synchronized
    override fun close() {
        closed = true
        pdf?.close()
    }
}
