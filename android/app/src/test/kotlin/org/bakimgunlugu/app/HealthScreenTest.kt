package org.bakimgunlugu.app

import org.bakimgunlugu.core.Me
import androidx.compose.ui.test.assertCountEquals
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import org.bakimgunlugu.core.DailyValue
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryLogin
import org.bakimgunlugu.core.DiaryProblem
import org.bakimgunlugu.core.DocumentInput
import org.bakimgunlugu.core.HealthImport
import org.bakimgunlugu.core.InvalidEntry
import org.bakimgunlugu.core.JPEG
import org.bakimgunlugu.core.MeasureInput
import org.bakimgunlugu.core.NewFile
import org.bakimgunlugu.core.PDF
import org.bakimgunlugu.core.SavedSource
import org.bakimgunlugu.core.StoredFile
import org.bakimgunlugu.core.parseCare
import org.bakimgunlugu.core.parseHealth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val sampleHealth = parseHealth(File("../../contract/expected/health.json").readText())

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w400dp-h6400dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HealthScreenTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    private val requests = mutableListOf<String>()
    private val documents = linkedMapOf<String, DocumentInput>()
    private val measures = mutableListOf<MeasureInput>()
    private val imports = mutableListOf<HealthImport>()
    private var fileProblem: DiaryException? = null
    private var view = sampleHealth
    private var me: Me? = null
    private lateinit var health: HealthViewModel

    private inner class Fake : FakeDiary() {
        var signedOut = false
        override fun me() = this@HealthScreenTest.me
        override fun signIn(password: String) { signedOut = false }
        override fun day(day: String) = expected("2026-12-23").also { check() }
        override fun care() = parseCare(File("../../contract/expected/care.json").readText()).also { check() }
        override fun health() = view.also { check() }
        private fun check() { if (signedOut) throw DiaryException(DiaryProblem.SIGNED_OUT, "Oturum kapandı.") }
        override fun saveDocument(id: String, document: DocumentInput) { documents[id] = document }
        override fun deleteDocument(id: String) { requests += "belge sil $id" }
        override fun saveFile(document: String, id: String, type: String, bytes: ByteArray) { requests += "$id $type"; fileProblem?.let { throw it } }
        override fun file(document: String, id: String) = photo()
        override fun deleteFile(document: String, id: String) { requests += "dosya sil $id" }
        override fun saveMeasure(id: String, measure: MeasureInput) { measures += measure }
        override fun importHealth(data: HealthImport) { imports += data }
        override fun deleteImported(source: String) { requests += "aktarılan sil $source" }
    }

    private val store by lazy { CredentialStore(File(folder.root, "diary"), DiaryLogin.serializer()) { SecretKeySpec(ByteArray(32) { 7 }, "AES") } }
    private val fake = Fake()

    private fun start(personal: Boolean = false, shared: List<Uri> = emptyList()) {
        if (personal) store.save(DiaryLogin("192.168.1.20:8443", "ABCDEFGHJKLMNP23"))
        val diary = DayViewModel(store, fake, makeDiary = { fake }, clock = { Instant.parse("2026-12-23T15:30:20Z") }, io = Dispatchers.Unconfined)
        val live = LiveViewModel(CredentialStore(File(folder.root, "source"), SavedSource.serializer()) { error("kullanılmaz") })
        health = HealthViewModel(diary, Dispatchers.Unconfined)
        compose.setContent { AppTheme { MainScreen(live, diary, shared, health = health) } }
        if (shared.isEmpty()) click("Bakım")
        compose.waitForIdle()
    }

    private fun photo(): ByteArray = ByteArrayOutputStream().also { Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
    private fun shows(text: String) = compose.onAllNodesWithText(text, substring = true).onFirst().assertExists()
    private fun click(text: String) {
        // Uzun bölüm ekrana sığmaz; dokunmadan önce kaydırılır.
        compose.onNode((hasText(text) or hasContentDescription(text)) and hasClickAction() and hasSetTextAction().not()).also { runCatching { it.performScrollTo() } }.performClick()
        compose.waitForIdle()
    }
    private fun type(label: String, text: String) {
        compose.onNode(hasContentDescription(label, substring = true) and hasSetTextAction()).performTextReplacement(text)
        compose.waitForIdle()
    }
    private fun capture(name: String) {
        compose.waitForIdle()
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        File("build/screenshots").apply { mkdirs() }.resolve(name).outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `belgeleri ve verileri gösterir`() {
        start()
        shows("50 gün kaldı")
        shows("Rapordaki aralığın altında")
        shows("7 günlük ortalama 9300 adım")
        capture("bakim-saglik.png")
        click("Kilo")
        shows("28,1 kg")
    }

    @Test @Config(qualifiers = "w400dp-h900dp-night-xhdpi") fun `belge formunu koyu temada gösterir`() {
        start()
        compose.runOnUiThread { health.addDocument() }
        shows("Örnek kip")
        capture("bakim-belge-koyu.png")
    }

    @Test fun `yarıda kalan yükleme kaldığı yerden aynı kimlikle sürer`() {
        start()
        click("Belge ekle")
        type("Kurum", "Örnek Hastane")
        compose.runOnUiThread { health.addFiles { listOf(NewFile("bir.pdf", PDF, ByteArray(3), "f1"), NewFile("iki.jpg", JPEG, ByteArray(3), "f2")) } }
        capture("bakim-belge.png")
        fileProblem = DiaryException(DiaryProblem.OTHER, "Dosyanın yüklendiği doğrulanamadı.")
        click("Kaydet")
        shows("Dosyanın yüklendiği doğrulanamadı.")
        shows("bir.pdf")
        fileProblem = null
        click("Kaydet")
        shows("Belge kaydedildi.")
        assertEquals(listOf("f1 $PDF", "f1 $PDF", "f2 $JPEG"), requests)
        assertEquals(DocumentInput("cozger", institution = "Örnek Hastane"), documents.values.single())
    }

    @Test fun `hatırlatma süresi seçilir`() {
        start()
        click("Belge ekle")
        shows("90 gün önce (önerilen)")
        click("Ne zaman hatırlatılsın?")
        click("180 gün önce")
        capture("bakim-belge-hatirlatma.png")
        click("Kaydet")
        assertEquals(DocumentInput("cozger", noticeDays = 180), documents.values.single())
    }

    @Test fun `eklenen dosya açılır, silinmesi onay ister`() {
        view = sampleHealth.copy(documents = sampleHealth.documents.map { if (it.id == "health-cozger") it.copy(editable = true, files = listOf(StoredFile("f1", JPEG))) else it })
        start()
        click("ÇÖZGER raporu")
        click("1. dosyayı aç (fotoğraf)")
        compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("Sayfa 1 / 1").fetchSemanticsNodes().isNotEmpty() }
        click("Geri")
        click("1. dosyayı sil")
        assertTrue(requests.isEmpty())
        click("Evet, sil")
        click("Belgeyi sil")
        click("Evet, sil")
        assertEquals(listOf("dosya sil f1", "belge sil health-cozger"), requests)
        shows("Belge ve dosyaları silindi.")
    }

    @Test fun `tansiyonu iki değerle kaydeder`() {
        start()
        click("Değer ekle")
        click("Ne ölçüldü?")
        click("Tansiyon")
        type("Büyük tansiyon", "105")
        click("Kaydet")
        shows("Sayıları rakamla yazın")
        type("Küçük tansiyon", "66")
        click("Kaydet")
        assertEquals(MeasureInput("bloodPressure", "2026-12-23", 105.0, 66.0), measures.single())
        shows("Tansiyon kaydedildi.")
    }

    @Test fun `sağlık uygulamasından aktarır, izin yoksa söyler`() {
        start(personal = true)
        compose.runOnUiThread { health.importFrom("Health Connect") { listOf(DailyValue("steps", "2026-12-22", 9100.4), DailyValue("weight", "2026-12-22", 0.0)) } }
        shows("Health Connect: 1 günlük değer aktarıldı.")
        assertEquals(HealthImport("Health Connect", listOf(DailyValue("steps", "2026-12-22", 9100.0))), imports.single())
        compose.runOnUiThread { health.importFrom("Health Connect") { throw InvalidEntry("Health Connect izni kapatılmış.") } }
        shows("izni kapatılmış")
        click("Örnek telefon: aktarılanları sil")
        click("Evet, sil")
        assertEquals(listOf("aktarılan sil Örnek telefon"), requests)
    }

    @Test fun `paylaşılan belge girişten sonra formda açılır, kaydetmeden gönderilmez`() {
        val context = RuntimeEnvironment.getApplication()
        val uri = Uri.parse("content://ornek.paylasan/rapor")
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { ByteArrayInputStream("%PDF-1.7 örnek".toByteArray()) }
        fake.signedOut = true
        start(personal = true, shared = listOf(uri))
        type("Günlüğün şifresi", "deneme şifresi")
        click("Giriş yap")
        shows("Kaydedince gönderilir")
        assertTrue(documents.isEmpty())
        click("Kaydet")
        assertEquals(PDF, requests.single().substringAfter(' '))
    }

    private fun member(vararg permissions: String) {
        me = Me("x", "Amca", "Ebeveyn", false, permissions.toList())
        store.save(DiaryLogin("192.168.1.20:8443", "ABCDEFGHJKLMNP23", name = "Amca"))
    }

    @Test fun `yazma izni olmayan kişi belgeyi okur, değiştiremez`() {
        member("health")
        view = view.copy(documents = view.documents.map { it.copy(files = listOf(StoredFile("d1", JPEG))) })
        start()
        shows("Bakım kayıtları sizinle paylaşılmıyor.")
        listOf("Belge ekle", "Değer ekle").forEach { compose.onAllNodesWithText(it).assertCountEquals(0) }
        compose.onAllNodesWithText("50 gün kaldı", substring = true).onFirst().performClick()
        compose.waitForIdle()
        shows("1. dosyayı aç")
        listOf("Kaydet", "Belgeyi sil").forEach { compose.onAllNodesWithText(it).assertCountEquals(0) }
        click("1. dosyayı aç (fotoğraf)")
        shows("Başka uygulamada aç")
    }

    @Test fun `belge izni olmayan kişide bölüm görünmez, paylaşılan belge açılmaz`() {
        member("care", "write")
        start(shared = listOf(Uri.parse("content://baska.uygulama/1")))
        click("Bakım")
        shows("Yapılacaklar")
        compose.onAllNodesWithText("Tıbbi belgeler").assertCountEquals(0)
        assertEquals(false, health.formOpen)
    }

    @Test fun `yalnız başka uygulamanın content adresi kabul edilir`() {
        fun share(uri: String) = sharedDocuments(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, Uri.parse(uri)), "org.bakimgunlugu.app")
        assertEquals(1, share("content://com.android.providers.downloads.documents/1").size)
        for (bad in listOf("file:///data/data/org.bakimgunlugu.app/no_backup/diary", "content://org.bakimgunlugu.app.photo/document/belge.pdf", "content://0@org.bakimgunlugu.app.photo/x", "https://ornek.com/a.pdf")) {
            assertTrue(bad, share(bad).isEmpty())
        }
        assertTrue(sharedDocuments(Intent(Intent.ACTION_MAIN), "org.bakimgunlugu.app").isEmpty())
    }

    @Test fun `belge olmayan dosya reddedilir`() {
        val context = RuntimeEnvironment.getApplication()
        val uri = Uri.parse("content://ornek.paylasan/metin")
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { ByteArrayInputStream("metin".toByteArray()) }
        assertThrows(InvalidEntry::class.java) { readDocument(context, uri) }
    }
}
