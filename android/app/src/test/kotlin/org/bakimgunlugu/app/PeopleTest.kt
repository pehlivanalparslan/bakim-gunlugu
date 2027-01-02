package org.bakimgunlugu.app

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.io.File
import java.time.Instant
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import org.bakimgunlugu.core.Account
import org.bakimgunlugu.core.AccountLogin
import org.bakimgunlugu.core.Bolus
import org.bakimgunlugu.core.ConsentInfo
import org.bakimgunlugu.core.DayView
import org.bakimgunlugu.core.Design
import org.bakimgunlugu.core.Diary
import org.bakimgunlugu.core.DiaryChoice
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryLogin
import org.bakimgunlugu.core.DiaryProblem
import org.bakimgunlugu.core.Entry
import org.bakimgunlugu.core.GlucoseLimits
import org.bakimgunlugu.core.GlucoseReading
import org.bakimgunlugu.core.GlucoseSource
import org.bakimgunlugu.core.GlucoseUpload
import org.bakimgunlugu.core.InsulinLog
import org.bakimgunlugu.core.InsulinSource
import org.bakimgunlugu.core.InviteInfo
import org.bakimgunlugu.core.InviteLink
import org.bakimgunlugu.core.Me
import org.bakimgunlugu.core.NewPerson
import org.bakimgunlugu.core.NightscoutLogin
import org.bakimgunlugu.core.PumpEvents
import org.bakimgunlugu.core.SavedSource
import org.bakimgunlugu.core.ServerInfo
import org.bakimgunlugu.core.Target
import org.bakimgunlugu.core.Vendor
import org.bakimgunlugu.core.parseCare
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val HOST = "gunluk.example.com:443"
private val LINK = InviteLink(HOST, "", "KOD-1234")
private const val UNTIL = "2026-12-30T18:30:00+03:00"

/** Birden çok günlüklü sunucu: davet, günlük seçimi ve kaydın doğru günlüğe gitmesi. Kurallar sunucudadır. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w400dp-h2600dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PeopleTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    private val ece = DiaryChoice("a", "Ece", "Refakatçi", false)
    private val can = DiaryChoice("b", "Can", "Günlük sahibi", true)
    private var diaries = listOf(ece, can)
    private var mayCreate = false
    private var consent: ConsentInfo? = null
    private var info = InviteInfo(newFamily = false, person = "Can", name = "Teyze", validUntil = UNTIL)
    private var signedIn = true
    private var target: Target? = null
    private val sent = mutableListOf<String>()

    private inner class Server(val diary: String?) : FakeDiary() {
        private fun check() { if (!signedIn) throw DiaryException(DiaryProblem.SIGNED_OUT, "Oturum kapandı.") }
        override fun server() = ServerInfo(true, consent)
        override fun open(diary: String?): Diary = Server(diary)
        override fun account(): Account { check(); return Account("teyze", "Teyze", mayCreate, false, diaries) }
        override fun signIn(password: String) { sent += "giriş $password"; signedIn = true }
        override fun signOut() { signedIn = false }
        override fun lookAtInvite(code: String) = if (code == LINK.invite) info else throw DiaryException(DiaryProblem.OTHER, "Davet kodu geçersiz.")
        override fun signUp(person: NewPerson): String { sent += "hesap $person"; signedIn = true; return "KURTAR-1" }
        override fun joinDiary(code: String): DiaryChoice { check(); sent += "katıl $code"; diaries = diaries + can; return can }
        override fun createDiary(person: String) = DiaryChoice("c", person, "Günlük sahibi", true).also { diaries = diaries + it }
        override val consent get() = this@PeopleTest.consent
        override fun giveConsent(version: String) { sent += "onay $version $diary"; this@PeopleTest.consent = this@PeopleTest.consent?.copy(givenAt = UNTIL) }
        override fun me(): Me {
            check()
            return Me("x", "Teyze", "", diaries.first { it.id == diary }.owner, listOf("glucose", "insulin", "meals", "write", "history", "care", "sharing"))
        }
        override fun day(day: String): DayView { check(); return expected("2026-12-23").copy(target = target) }
        override fun care() = parseCare(File("../../contract/expected/care.json").readText())
        override fun saveEntry(id: String, entry: Entry) { sent += "kayıt ${entry.type} $diary" }
        override fun savePumpEvents(events: PumpEvents) { sent += "doz $diary" }
        override fun saveGlucose(upload: GlucoseUpload) { sent += "ölçüm ${upload.readings.size} $diary" }
    }

    private fun <T> store(name: String, type: kotlinx.serialization.KSerializer<T>) = CredentialStore(File(folder.root, name), type) { SecretKeySpec(ByteArray(32) { 7 }, "AES") }
    private val logins by lazy { store("diary", DiaryLogin.serializer()) }
    private val sources by lazy { store("source", SavedSource.serializer()) }
    private lateinit var model: DayViewModel
    private lateinit var live: LiveViewModel
    private val pumps by lazy { store("pump", SavedSource.serializer()) }
    private val pump by lazy {
        PumpViewModel(pumps, makeSource = {
            object : InsulinSource {
                override fun readings(minutes: Int) = emptyList<GlucoseReading>()
                override fun insulin(from: Instant, to: Instant) = InsulinLog(listOf(Bolus("b$from", from.plusSeconds(60), 2.5, null, false, false, null)), emptyList(), incomplete = false, from, to)
            }
        }, io = Dispatchers.Unconfined)
    }

    private fun start(login: DiaryLogin? = DiaryLogin(HOST, "", name = "teyze", many = true, diary = "a", person = "Ece"), invite: InviteLink? = null, firstRun: Boolean = false) {
        login?.let(logins::save)
        val sample = object : FakeDiary() { override fun day(day: String) = expected("2026-12-23") }
        model = DayViewModel(logins, sample, makeDiary = { Server(it.diary) }, clock = { Instant.parse("2026-12-23T15:30:20Z") }, io = Dispatchers.Unconfined)
        live = LiveViewModel(sources, makeSource = { object : GlucoseSource { override fun readings(minutes: Int) = listOf(GlucoseReading(Instant.now().minusSeconds(60), 120, null)) } }, io = Dispatchers.Unconfined)
        compose.setContent { AppTheme { MainScreen(live, model, invite = invite, firstRun = firstRun, pump = pump) } }
        compose.waitForIdle()
    }

    private fun shows(text: String) = compose.onAllNodesWithText(text, substring = true).onFirst().assertExists()
    private fun hides(text: String) = compose.onAllNodesWithText(text, substring = true).assertCountEquals(0)
    private fun click(text: String) {
        compose.onNode((hasText(text) or hasContentDescription(text)) and hasClickAction() and hasSetTextAction().not()).performClick()
        compose.waitForIdle()
    }
    private fun type(label: String, text: String) {
        compose.onNode(hasContentDescription(label, substring = true) and hasSetTextAction()).performTextReplacement(text)
        compose.waitForIdle()
    }
    private fun capture(name: String): Bitmap {
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        File("build/screenshots").apply { mkdirs() }.resolve(name).outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return image
    }

    @Test fun `iki çocuğun kaydı kendi günlüğüne gider, ad her ekranda yazar`() {
        start()
        shows("Günlük: Ece")
        compose.add("İnsülin")
        shows("Günlük: Ece")
        // Form açıkken günlük değiştirilemez.
        hides("Günlük değiştir")
        type("Verilen doz", "2")
        capture("cok-gunluk-doz.png")
        click("Ece için kaydet")
        assertEquals("kayıt insulin a", sent.last())

        click("Günlük değiştir")
        click("Can")
        shows("Günlük: Can")
        hides("Günlük: Ece")
        compose.add("İnsülin")
        type("Verilen doz", "3")
        click("Can için kaydet")
        assertEquals("kayıt insulin b", sent.last())
        assertEquals("b" to "Can", logins.load()!!.let { it.diary to it.person })
    }

    @Test fun `iki günlüğü olan kişi girişte hangisini açacağını seçer`() {
        signedIn = false
        start(DiaryLogin(HOST, "", name = "teyze", many = true))
        type("Günlüğün şifresi", "uzun bir şifre 1")
        click("Giriş yap")
        shows("Kimin günlüğünü açacaksınız?")
        capture("cok-gunluk-secim.png")
        click("Ece")
        shows("Günlük: Ece")
    }

    @Test fun `davet bağlantısı hesap açar, günlüğe katar ve kurtarma kodunu bir kez gösterir`() {
        diaries = emptyList()
        signedIn = false
        consent = ConsentInfo("v1", "Ali, ali@example.com", "Paris", UNTIL)
        start(login = null, invite = LINK)
        shows("Can için tutulan günlüğe \"Teyze\" adıyla davet edildiniz.")
        type("Kullanıcı adı", "teyze")
        type("Yeni şifre (en az", "kısa")
        type("Yeni şifre, tekrar", "kısa")
        compose.onNodeWithText("Hesap aç").assertIsNotEnabled()
        click("Aydınlatma metnini okudum.")
        capture("cok-gunluk-davet.png")
        click("Hesap aç")
        shows("Şifre en az 12 karakter olmalı.")
        type("Yeni şifre (en az", "uzun bir şifre 1")
        type("Yeni şifre, tekrar", "uzun bir şifre 1")
        click("Hesap aç")
        assertEquals(listOf("hesap ${NewPerson(LINK.invite, "teyze", "Teyze", "uzun bir şifre 1", "v1")}", "katıl KOD-1234"), sent)
        shows("KURTAR-1")
        click("Kaydettim, devam et")
        hides("KURTAR-1")
        shows("Günlük: Can")
        // Kişi istemedikçe şifre telefonda kalmaz.
        assertEquals(DiaryLogin(HOST, "", null, "teyze", true, "b", "Can"), logins.load())
    }

    @Test fun `bağlanma ekranı davetsiz kişiye kimden isteyeceğini söyler, yapıştırılan bağlantıyı açar`() {
        diaries = emptyList()
        signedIn = false
        start(login = null)
        compose.runOnIdle { model.openConnect() }
        compose.waitForIdle()
        shows("günlüğü tutan kişiden isteyin")
        shows("yeni aile daveti isteyin")
        capture("baglanma-secimi.png")
        type("Davet bağlantısı", "KOD-1234")
        click("Daveti aç")
        shows("Bu bir davet bağlantısı değil.")
        type("Davet bağlantısı", LINK.web)
        click("Daveti aç")
        shows("Can için tutulan günlüğe \"Teyze\" adıyla davet edildiniz.")
    }

    @Test fun `evdeki sunucunun davetinde kişi yalnız şifresini belirler`() {
        signedIn = false
        start(login = null, invite = InviteLink("192.168.1.20:8443", "ABCDEFGHJKLMNP23", LINK.invite))
        shows("Davetiniz hazır.")
        hides("Güvenlik kodu")
        capture("baglanma-davetle.png")
        click("Adresi ve kodları düzelt")
        shows("Güvenlik kodu")
    }

    @Test fun `evdeki sunucunun daveti bağlanma formundan sonra hesap sayfasını açar`() {
        diaries = emptyList()
        signedIn = false
        val home = InviteLink("192.168.1.20:8443", "ABCDEFGHJKLMNP23", LINK.invite)
        start(login = null, invite = home)
        compose.runOnIdle {
            assertTrue(model.connecting)
            model.connect("", "", "uzun bir şifre 1", false, invite = home.web)
        }
        compose.waitForIdle()
        compose.runOnIdle { assertTrue(!model.connecting) }
        shows("Can için tutulan günlüğe \"Teyze\" adıyla davet edildiniz.")
    }

    @Test fun `hesabı olan kişi daveti onaylayarak katılır`() {
        diaries = listOf(ece)
        start(invite = LINK)
        shows("teyze hesabıyla katılacaksınız.")
        assertTrue(sent.isEmpty())
        click("Katıl")
        assertEquals("katıl KOD-1234", sent.last())
        shows("Günlük: Can")
        assertNull(model.invitation)
    }

    @Test fun `geçersiz davet ve başka sunucunun daveti nedenini söyler`() {
        start(invite = LINK.copy(invite = "ESKI"))
        shows("Davet kodu geçersiz.")
        click("Vazgeç", 0)
        shows("Günlük: Ece")
        compose.runOnIdle { model.invitation = LINK.copy(address = "baska.example.com:443") }
        compose.waitForIdle()
        shows("Bu telefon başka bir sunucuya bağlı")
    }
    private fun click(text: String, index: Int) {
        compose.onAllNodes((hasText(text) or hasContentDescription(text)) and hasClickAction())[index].performClick()
        compose.waitForIdle()
    }

    @Test fun `yeni günlük kurulur ve sahibi açık rıza vermeden kayıt ekranı açılmaz`() {
        diaries = emptyList()
        mayCreate = true
        consent = ConsentInfo("v1", "Ali, ali@example.com", "Paris")
        start(DiaryLogin(HOST, "", name = "teyze", many = true))
        shows("Merhaba Teyze")
        click("Yeni günlük kur")
        type("Günlük kimin için?", "Deniz")
        click("Günlüğü kur")
        shows("Aydınlatma ve açık rıza")
        hides("Teyitli insülin")
        compose.onNodeWithText("Onayla").assertIsNotEnabled()
        listOf("Sağlık verilerimin", "Bu verilerin yukarıda", "Kayıtlar bana veya").forEach { compose.onNode(hasText(it, substring = true) and hasClickAction()).performClick() }
        click("Onayla")
        assertEquals("onay v1 c", sent.last())
        shows("Günlük: Deniz")
        shows("Teyitli insülin")
    }

    @Test fun `sensör yalnız seçilen günlüğe yazılır`() {
        sources.save(SavedSource(NightscoutLogin.parse("https://ornek.example", "")!!, historySent = true))
        start(DiaryLogin(HOST, "", name = "teyze", many = true, diary = "b", person = "Can"))
        // İki günlük varken sahibi olunan günlüğe bile kendiliğinden yazılmaz.
        assertTrue(sent.none { it.startsWith("ölçüm") })
        shows("Kimin sensörü olduğunu kontrol edin.")
        compose.onNode(hasText("Verileri kişisel günlüğe kaydet", substring = true) and hasClickAction()).performClick()
        compose.waitForIdle()
        assertEquals("ölçüm 1 b", sent.last())
        hides("Kimin sensörü olduğunu kontrol edin.")
        compose.runOnIdle { model.openDiary(ece) }
        compose.waitForIdle()
        compose.runOnIdle { live.refreshNow() }
        compose.waitForIdle()
        shows("Kimin sensörü olduğunu kontrol edin.")
        assertTrue(sent.none { it.endsWith(" a") })
        assertEquals(DiaryLogin(HOST, "", name = "teyze", many = true, diary = "b").who, sources.load()!!.diary)
    }

    @Test fun `pompanın dozları yalnız seçilen günlüğe yazılır`() {
        val glooko = AccountLogin(Vendor.GLOOKO, "ornek@example.com", "x", false)
        pumps.save(SavedSource(glooko, insulinSentTo = Instant.now().epochSecond))
        start(DiaryLogin(HOST, "", name = "teyze", many = true, diary = "b", person = "Can"))
        click("Canlı")
        assertTrue(sent.none { it.startsWith("doz") })
        shows("Yalnız pompa Can için kullanılıyorsa açın")
        compose.onNode(hasText("Pompa dozlarını kişisel günlüğe kaydet") and hasClickAction()).performClick()
        compose.waitForIdle()
        // Yeni seçilen günlük eski kayıtları almadı; üç ay baştan gönderilir.
        assertTrue(sent.count { it == "doz b" } > 80)
        compose.runOnIdle { model.openDiary(ece) }
        compose.waitForIdle()
        compose.runOnIdle { pump.refreshNow() }
        compose.waitForIdle()
        assertTrue(sent.none { it == "doz a" })
        assertEquals(DiaryLogin(HOST, "", name = "teyze", many = true, diary = "b").who, pumps.load()!!.diary)
    }

    @Test fun `rehberde açılan davet bitince rehber kaldığı adımdan sürer`() {
        diaries = emptyList()
        signedIn = false
        start(login = null, firstRun = true)
        click("Kuruluma başla")
        shows("Adım 1 / 5")
        compose.runOnIdle { model.openInvite(LINK) }
        compose.waitForIdle()
        shows("Can için tutulan günlüğe")
        type("Kullanıcı adı", "teyze")
        type("Yeni şifre (en az", "uzun bir şifre 1")
        type("Yeni şifre, tekrar", "uzun bir şifre 1")
        click("Hesap aç")
        click("Kaydettim, devam et")
        shows("Adım 1 / 5")
        assertEquals("Can", model.person)
    }

    @Test fun `açık günlüğe yazılmayan sensör o kişinin aralığıyla çizilmez`() {
        target = Target(90, 150, 70)
        sources.save(SavedSource(NightscoutLogin.parse("https://ornek.example", "")!!, historySent = true))
        AppLimits.save(RuntimeEnvironment.getApplication(), GlucoseLimits.GENERAL)
        start()
        shows("Kimin sensörü olduğunu kontrol edin.")
        assertEquals(GlucoseLimits.GENERAL, AppLimits.current)
        for (design in Design.entries) {
            AppDesign.choose(RuntimeEnvironment.getApplication(), design)
            compose.waitForIdle()
            capture("cok-gunluk-canli-${design.key}.png")
        }
        AppDesign.choose(RuntimeEnvironment.getApplication(), Design.UFUK)
        compose.runOnIdle { live.saveToDiary(true, model.who) }
        compose.waitForIdle()
        assertEquals(GlucoseLimits.of(target), AppLimits.current)
        AppLimits.save(RuntimeEnvironment.getApplication(), GlucoseLimits.GENERAL)
    }

    @Test fun `davet sayfasındaki kare kod bağlantının kendisidir`() {
        compose.setContent { AppTheme { androidx.compose.foundation.layout.Column { InviteShare(LINK) } } }
        val image = compose.onNodeWithContentDescription("Davet bağlantısının kare kodu").captureToImage().asAndroidBitmap()
        val pixels = IntArray(image.width * image.height).also { image.copy(Bitmap.Config.ARGB_8888, false).getPixels(it, 0, image.width, 0, 0, image.width, image.height) }
        val read = QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(image.width, image.height, pixels)))).text
        assertEquals(LINK, InviteLink.parse(read))
    }
}
