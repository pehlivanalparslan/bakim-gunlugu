package org.bakimgunlugu.app

import android.Manifest
import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.PermissionRequest
import android.webkit.WebResourceRequest
import android.webkit.WebView
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import org.bakimgunlugu.core.Appointment
import org.bakimgunlugu.core.AppointmentsView
import org.bakimgunlugu.core.Booking
import org.bakimgunlugu.core.BookingNotice
import org.bakimgunlugu.core.CallPage
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryLogin
import org.bakimgunlugu.core.DiaryProblem
import org.bakimgunlugu.core.Institution
import org.bakimgunlugu.core.NamedCode
import org.bakimgunlugu.core.Professional
import org.bakimgunlugu.core.SavedSource
import org.bakimgunlugu.core.SharePart
import org.bakimgunlugu.core.SharedRecords
import org.bakimgunlugu.core.SharedSection
import org.bakimgunlugu.core.Sharing
import org.bakimgunlugu.core.SharingInput
import org.bakimgunlugu.core.VideoCall
import org.bakimgunlugu.core.parseCare
import org.bakimgunlugu.core.parseHealth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val doctor = Professional("ornek-doktor-a", "doctor", "Doktor", "Örnek Doktor A", "Çocuk endokrinolojisi", "Uydurma profil.", listOf("tr"), 30, null,
    listOf("2026-12-30T14:00:00+03:00", "2026-12-31T09:00:00+03:00"))
private val nurse = Professional("ornek-hemsire-a", "nurse", "Hemşire", "Örnek Hemşire A", "Diyabet eğitimi", languages = listOf("tr"), minutes = 30)
private val hospital = doctor.copy(id = "ornek-doktor-c", name = "Örnek Doktor C", institution = Institution("Örnek Özel Hastane", "Uydurma adres", "0000 000 00 00"), slots = listOf("2026-12-31T10:00:00+03:00"))
private val upcoming = Appointment("r1", doctor, "online", "2026-12-30T14:00:00+03:00", "2026-12-30T14:30:00+03:00", "upcoming", "2026-12-30T13:50:00+03:00", bookedBy = "Deniz")
private val open = AppointmentsView(
    enabled = true, sample = true, now = "2026-12-28T10:00:00+03:00", mayBook = true, emergency = "Bu bölüm acil durumlar için değildir.", notice = BookingNotice("v1", listOf("Yüz yüze muayenenin yerini tutmaz."), listOf("Muayene kurumda yapılır.")),
    kinds = listOf(NamedCode("doctor", "Doktor"), NamedCode("nurse", "Hemşire")), days = listOf(7, 14), keeps = listOf(NamedCode("visit", "Görüşme bitince kapansın"), NamedCode("week", "7 gün")),
    parts = listOf(SharePart("summary", "Randevu özeti", "Aralıkta geçen süre ve notlar", true), SharePart("health", "Tahliller", "Tahlil sonuçları", false)),
)
private const val SAMPLE = "uzmanlar ve saatler uydurmadır"

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w400dp-h6400dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppointmentsScreenTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    private val requests = mutableListOf<String>()
    private val bookings = mutableListOf<Pair<String, Booking>>()
    private val shares = mutableListOf<SharingInput>()
    private var problem: DiaryException? = null
    private var view = open

    private inner class Fake : FakeDiary() {
        override fun day(day: String) = expected("2026-12-23")
        override fun care() = parseCare(File("../../contract/expected/care.json").readText())
        override fun health() = parseHealth(File("../../contract/expected/health.json").readText())
        override fun appointments() = view
        override fun professionals(visit: String) = (if (visit == "online") listOf(doctor, nurse) else listOf(hospital)).also { requests += "uzmanlar $visit" }
        override fun previewSharing(sharing: SharingInput) = SharedRecords(listOf(SharedSection("Özet", listOf("Aralıkta %70"))))
        override fun book(id: String, booking: Booking) { bookings += id to booking; problem?.let { throw it } }
        override fun cancelAppointment(id: String) { requests += "iptal $id" }
        override fun share(id: String, sharing: SharingInput) { shares += sharing }
        override fun stopSharing(id: String) { requests += "durdur $id" }
        override fun sharedRecords(id: String) = SharedRecords()
        override fun joinCall(id: String) = CallPage("https://192.168.1.20:8443/gorusme.html", VideoCall(true, endsAt = upcoming.endsAt)) { false }.also { requests += "katıl $id" }
    }

    private fun start() {
        val fake = Fake()
        val diary = DayViewModel(CredentialStore(File(folder.root, "diary"), DiaryLogin.serializer()) { error("kullanılmaz") }, fake, makeDiary = { fake }, clock = { Instant.parse("2026-12-23T15:30:20Z") }, io = Dispatchers.Unconfined)
        val live = LiveViewModel(CredentialStore(File(folder.root, "source"), SavedSource.serializer()) { error("kullanılmaz") })
        compose.setContent { AppTheme { MainScreen(live, diary) } }
        click("Bakım")
    }

    private fun shows(text: String) = compose.onAllNodesWithText(text, substring = true).onFirst().assertExists()
    private fun hides(text: String) = compose.onAllNodesWithText(text, substring = true).assertCountEquals(0)
    private fun click(text: String) {
        compose.onAllNodes((hasText(text) or hasContentDescription(text)) and hasClickAction() and hasSetTextAction().not()).onFirst().also { runCatching { it.performScrollTo() } }.performClick()
        compose.waitForIdle()
    }
    private fun capture(name: String) {
        compose.waitForIdle()
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        File("build/screenshots").apply { mkdirs() }.resolve(name).outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `kapalı sunucuda hiçbir şey görünmez`() {
        view = AppointmentsView(enabled = false)
        start()
        hides("Uzman görüşmesi")
        hides("Randevu al")
    }

    @Test fun `randevu alırken 112 ve örnek uyarısı görünür, kayıtlar seçili gelmez, onaysız gönderilmez`() {
        start()
        shows("Acil durumda önce 112.")
        shows(SAMPLE)
        click("Randevu al")
        shows("Acil durumda önce 112.")
        shows(SAMPLE)
        click("Hemşire")
        hides("Örnek Doktor A")
        shows("Boş saat yok")
        click("Hepsi")
        capture("uzman-liste.png")
        click("Örnek Doktor A")
        shows(SAMPLE)
        hides("09:00")
        click("31 Aralık Perşembe")
        capture("uzman-profil.png")
        click("09:00")
        shows("Acil durumda önce 112.")
        shows(SAMPLE)
        compose.onNodeWithText("Randevu özeti").assertIsOff()
        compose.onNodeWithText("Tahliller").assertIsNotEnabled()
        click("Randevuyu al")
        shows("Randevu acil durum için değildir")
        click("Durum acil değil")
        click("Bilgilendirmeyi okudum, uzaktan görüşmeyi kabul ediyorum")
        click("Randevu özeti")
        click("Randevuyu al")
        shows("Seçtiğiniz kayıtların gösterilmesini onaylayın")
        assertTrue(bookings.isEmpty())
        click("Uzmanın göreceğine bak")
        shows("Aralıkta %70")
        click("Seçtiğim sağlık kayıtlarının Örnek Doktor A tarafından, seçtiğim süre boyunca görülmesine açık rıza veriyorum")
        capture("uzman-randevu.png")
        // Süre değişince verilen rıza ve önizleme geçmez.
        click("7 gün")
        hides("Aralıkta %70")
        click("Randevuyu al")
        assertTrue(bookings.isEmpty())
        click("Seçtiğim sağlık kayıtlarının Örnek Doktor A tarafından, seçtiğim süre boyunca görülmesine açık rıza veriyorum")
        problem = DiaryException(DiaryProblem.OTHER, "Randevunun alındığı doğrulanamadı.")
        click("Randevuyu al")
        shows("Randevunun alındığı doğrulanamadı.")
        problem = null
        click("Randevuyu al")
        shows("Randevu alındı: Örnek Doktor A")
        assertEquals(2, bookings.size)
        assertEquals(bookings[0], bookings[1])
        assertEquals(Booking("ornek-doktor-a", "online", "2026-12-31T09:00:00+03:00", null, true, true, "v1", SharingInput(listOf("summary"), 7, "week", true)), bookings[1].second)
    }

    @Test fun `paylaşımı değiştirir, durdurur ve randevuyu onayla iptal eder`() {
        view = open.copy(appointments = listOf(upcoming.copy(sharing = Sharing(listOf("summary"), listOf("Randevu özeti"), 7, "visit", "2026-12-29T14:00:00+03:00", "2026-12-30T14:30:00+03:00", open = false, ended = false, givenBy = "Deniz"))))
        start()
        click("Örnek Doktor A")
        hides("Görüşmeye katıl")
        shows("Katılma düğmesi")
        shows("Rızayı veren: Deniz")
        capture("uzman-ayrinti.png")
        click("Paylaşımı değiştir")
        click("Paylaşımı kaydet")
        shows("Seçtiğiniz kayıtların gösterilmesini onaylayın")
        click("Seçtiğim sağlık kayıtlarının Örnek Doktor A tarafından, seçtiğim süre boyunca görülmesine açık rıza veriyorum")
        click("Paylaşımı kaydet")
        shows("Paylaşım kaydedildi.")
        assertEquals(listOf(SharingInput(listOf("summary"), 7, "visit", true)), shares)
        click("Paylaşımı durdur")
        click("Randevuyu iptal et")
        assertEquals(listOf("durdur r1"), requests)
        click("Evet, iptal et")
        assertEquals(listOf("durdur r1", "iptal r1"), requests)
        shows("Randevu iptal edildi.")
    }

    @Test fun `yalnız okuyabilen kişi randevu alamaz ve değiştiremez, paketi bitenin randevusu sürer`() {
        view = open.copy(mayBook = false, appointments = listOf(upcoming))
        start()
        hides("Randevu al")
        click("Örnek Doktor A")
        listOf("Kayıt paylaş", "Randevuyu iptal et").forEach { compose.onAllNodes(hasText(it) and hasClickAction()).assertCountEquals(0) }
        click("Vazgeç")
        view = open.copy(needsPlan = true, appointments = listOf(upcoming))
        click("Örnek Doktor A")
        click("Vazgeç")
        shows("bireysel ve aile paketindedir")
        // Paket yalnız görüntülü randevuyu kapatır.
        requests.clear()
        click("Randevu al")
        shows("Örnek Doktor C")
        click("Görüntülü görüşme")
        shows("bireysel ve aile paketindedir")
        hides("Örnek Doktor C")
        assertEquals(listOf("uzmanlar inPerson"), requests)
        click("Vazgeç")
        // Yüz yüze randevuyu bilmeyen eski sunucu.
        view = open.copy(needsPlan = true, notice = BookingNotice("v1", listOf("Bilgi")), appointments = listOf(upcoming))
        click("Örnek Doktor A")
        click("Vazgeç")
        compose.onAllNodes(hasText("Randevu al") and hasClickAction()).assertCountEquals(0)
    }

    @Test fun `yüz yüze randevuda kurum, adres ve kendi bilgilendirmesi görünür`() {
        start()
        click("Randevu al")
        click("Yüz yüze")
        hides("Örnek Doktor A")
        shows("Devlet hastanesi randevusu MHRS'den alınır")
        shows("Örnek Özel Hastane")
        capture("yuz-yuze-liste.png")
        click("Örnek Doktor C")
        shows("Yüz yüze, 30 dakika")
        shows("Uydurma adres")
        // Örnek numara aranabilir görünmez.
        compose.onAllNodes(hasText("0000 000 00 00", substring = true) and hasClickAction()).assertCountEquals(0)
        capture("yuz-yuze-profil.png")
        click("10:00")
        shows("Örnek Özel Hastane, Uydurma adres")
        shows("Muayene kurumda yapılır.")
        hides("Yüz yüze muayenenin yerini tutmaz.")
        capture("yuz-yuze-onay.png")
        click("Başka saat seç")
        shows("Yüz yüze, 30 dakika")
        click("10:00")
        click("Durum acil değil")
        click("Bilgilendirmeyi okudum")
        click("Randevuyu al")
        shows("Randevu alındı: Örnek Doktor C")
        assertEquals(Booking("ornek-doktor-c", "inPerson", "2026-12-31T10:00:00+03:00", null, true, true, "v1"), bookings.single().second)
    }

    @Test @Config(qualifiers = "w400dp-h900dp-night-xhdpi") fun `görüşmeye onayla katılır, geri tuşu sormadan kesmez`() {
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        view = open.copy(appointments = listOf(upcoming.copy(state = "joinable")))
        start()
        click("Örnek Doktor A")
        click("Görüşmeye katıl")
        shows("Görüşme kaydedilmez")
        capture("uzman-katil-koyu.png")
        assertTrue(requests.isEmpty())
        click("Acil değil, katıl")
        assertEquals(listOf("katıl r1"), requests)
        shows("Görüntülü görüşme")
        click("Görüşmeden ayrıl")
        click("Hayır, kalsın")
        shows("Görüntülü görüşme")
        click("Görüşmeden ayrıl")
        click("Evet, ayrıl")
        shows("Acil durumda önce 112.")
    }

    private class Asked(private val from: String) : PermissionRequest() {
        var granted: List<String>? = null
        override fun getOrigin(): Uri = Uri.parse(from)
        override fun getResources() = arrayOf(RESOURCE_VIDEO_CAPTURE, RESOURCE_AUDIO_CAPTURE, RESOURCE_PROTECTED_MEDIA_ID)
        override fun grant(resources: Array<String>) { granted = resources.toList() }
        override fun deny() { granted = emptyList() }
    }

    private fun link(url: String) = object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(url)
        override fun isForMainFrame() = true
        override fun isRedirect() = false
        override fun hasGesture() = true
        override fun getMethod() = "GET"
        override fun getRequestHeaders() = emptyMap<String, String>()
    }

    @Test fun `bilet, kamera ve mikrofon yalnız kendi sunucumuzun sayfasına verilir`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val page = CallPage("https://192.168.1.20:8443/gorusme.html", VideoCall(false, "wss://g.example", "gizli-bilet", upcoming.endsAt)) { false }
        val permissions = CallPermissions(page, context)
        fun ask(from: String) = Asked(from).also(permissions::onPermissionRequest).granted
        assertEquals(emptyList<String>(), ask("https://192.168.1.20:8443/"))
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        assertEquals(listOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE), ask("https://192.168.1.20:8443/"))
        shadowOf(context).grantPermissions(Manifest.permission.CAMERA)
        assertEquals(listOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE, PermissionRequest.RESOURCE_AUDIO_CAPTURE), ask("https://192.168.1.20:8443/"))
        assertEquals(emptyList<String>(), ask("https://kotu.example/"))

        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val web = WebView(activity)
        val client = CallClient(page, "Örnek Doktor A") {}
        client.onPageFinished(web, "https://kotu.example/")
        assertFalse(shadowOf(web).lastEvaluatedJavascript.orEmpty().contains("gizli-bilet"))
        client.onPageFinished(web, page.address)
        assertTrue(shadowOf(web).lastEvaluatedJavascript.contains("gizli-bilet"))

        assertTrue(client.shouldOverrideUrlLoading(web, link("https://kotu.example/")))
        assertEquals(null, shadowOf(activity).nextStartedActivity)
        assertTrue(client.shouldOverrideUrlLoading(web, link("tel:112")))
        assertEquals("tel:112", shadowOf(activity).nextStartedActivity?.dataString)
    }
}
