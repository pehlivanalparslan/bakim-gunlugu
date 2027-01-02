package org.bakimgunlugu.app

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import java.io.File
import java.time.Instant
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import org.bakimgunlugu.core.AccountLogin
import org.bakimgunlugu.core.Basal
import org.bakimgunlugu.core.BasalRate
import org.bakimgunlugu.core.Bolus
import org.bakimgunlugu.core.AlertProfile
import org.bakimgunlugu.core.AlertSettings
import org.bakimgunlugu.core.DexcomLogin
import org.bakimgunlugu.core.DexcomRegion
import org.bakimgunlugu.core.GlucoseHistory
import org.bakimgunlugu.core.GlucoseReading
import org.bakimgunlugu.core.GlucoseSource
import org.bakimgunlugu.core.InsulinLog
import org.bakimgunlugu.core.InsulinSource
import org.bakimgunlugu.core.LibreLogin
import org.bakimgunlugu.core.LoopStatus
import org.bakimgunlugu.core.LoopStatusSource
import org.bakimgunlugu.core.NightscoutLogin
import org.bakimgunlugu.core.SavedSource
import org.bakimgunlugu.core.SourceDraft
import org.bakimgunlugu.core.SourceError
import org.bakimgunlugu.core.SourceException
import org.bakimgunlugu.core.SourceLogin
import org.bakimgunlugu.core.Trend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val dexcom = DexcomLogin("ornek", "dogru", DexcomRegion.OUTSIDE_US)
private fun person(name: String) = LibreLogin("ornek@example.com", name, name, "https://api-eu.libreview.io", "anahtar", "ozet")

private fun history(value: Int, minutesAgo: Long = 0, trend: Trend? = Trend.SLIGHT_UP) = Instant.now().minusSeconds(minutesAgo * 60 + 5).let { last ->
    (143 downTo 0).map { GlucoseReading(last.minusSeconds(it * 300L), value + it % 40, trend) }
}

/** Sahte kaynak ve Android Keystore yerine sıradan bir anahtar kullanılır; telefonun anahtar deposu burada sınanmaz. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w400dp-h900dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LiveScreenTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    private val file by lazy { File(folder.root, "source") }
    private val store by lazy { CredentialStore(file, SavedSource.serializer()) { SecretKeySpec(ByteArray(32) { 7 }, "AES") } }
    private val asked = mutableListOf<SourceLogin>()
    private var reply: (SourceLogin) -> List<GlucoseReading> = { login ->
        if ((login as? DexcomLogin)?.password == "yanlis") throw SourceException(SourceError.BAD_LOGIN)
        history(if (login.person == "Deniz Örnek") 187 else 123)
    }
    private var found: (SourceDraft.Request.People) -> List<SourceLogin> = { listOf(person("Ada Örnek"), person("Deniz Örnek")) }
    private var model by mutableStateOf<LiveViewModel?>(null)

    private val diary by lazy { sampleModel(object : FakeDiary() { override fun day(day: String) = expected("2026-12-23") }) }

    private fun newModel() = LiveViewModel(
        store,
        makeSource = { login ->
            object : GlucoseSource {
                override fun readings(minutes: Int) = reply(login.also { asked += it })
            }
        },
        askPeople = { found(it) },
        io = Dispatchers.Unconfined,
    )

    private fun start() {
        model = newModel()
        compose.setContent {
            AppTheme {
                model?.let { key(it) { MainScreen(it, diary) } }
            }
        }
    }

    private fun restart() {
        compose.runOnIdle { model = newModel() }
        compose.waitForIdle()
    }

    private fun shows(text: String) = compose.onAllNodesWithText(text, substring = true).onFirst().assertExists()
    private fun hides(text: String) = compose.onAllNodesWithText(text, substring = true).assertCountEquals(0)
    private fun click(text: String) {
        val node = hasText(text, substring = text.length > 12) and hasClickAction()
        val scrolled = node and hasAnyAncestor(hasScrollAction())
        // Sekmeler ve iletişim kutusu kaydırılan alanın dışındadır.
        if (compose.onAllNodes(scrolled).fetchSemanticsNodes().isNotEmpty()) compose.onNode(scrolled).performScrollTo()
        compose.onNode(node).performClick()
        compose.waitForIdle()
    }
    private fun type(label: String, text: String) = compose.onNodeWithContentDescription(label).performTextReplacement(text)

    private fun capture(name: String) {
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        File("build/screenshots").apply { mkdirs() }.resolve(name).outputStream()
            .use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `giriş, ölçüm, yeniden açma ve çıkış`() {
        start()
        shows("Teyitli insülin")
        click("Canlı")
        click("Sensörü bağla")
        capture("kaynak-secimi.png")
        click("Dexcom")
        compose.onNodeWithText("Bağlan").assertIsNotEnabled()
        type("E-posta veya kullanıcı adı", " ornek ")
        type("Dexcom şifresi", "yanlis")
        capture("canli-giris.png")
        click("Bağlantıyı dene")
        shows("Dexcom girişi kabul etmedi")
        assertNull(store.load())

        type("Dexcom şifresi", "dogru")
        hides("Dexcom girişi kabul etmedi")
        // Deneme hiçbir şey saklamaz.
        click("Bağlantıyı dene")
        shows("Bağlantı çalışıyor. Son ölçüm: ")
        assertNull(store.load())
        click("Bağlan")
        shows("123")
        shows("Yükseliyor")
        shows("Son 24 saat")
        // En yeni ölçümde açılır; önceki saatler kaydırılınca görünür.
        val chart = compose.onNode(SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.HorizontalScrollAxisRange))
        val axis = chart.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.HorizontalScrollAxisRange]
        assertTrue("${axis.value()} / ${axis.maxValue()}", axis.maxValue() > 0 && axis.maxValue() - axis.value() <= 2)
        assertEquals(dexcom to 123, store.load()?.let { it.login to it.last?.mgdl })
        // Dosyada hesap ve şifre okunur halde durmaz.
        assertFalse(file.readBytes().decodeToString().let { "ornek" in it || "dogru" in it })
        capture("canli.png")

        // Yeniden açılınca canlı sekmeyle başlar.
        restart()
        shows("123")
        click("Kaynağı değiştir")
        shows("Dexcom · ornek")
        click("Bağlantıyı kes")
        click("Kes ve girişi sil")
        shows("Sensör bağlı değil")
        assertFalse(file.exists())
    }

    @Test fun `Libre hesabında kişi seçilmeden değer gösterilmez`() {
        start()
        click("Canlı")
        click("Sensörü bağla")
        click("FreeStyle Libre")
        type("LibreLinkUp e-postası", "ornek@example.com")
        type("LibreLinkUp şifresi", "dogru")
        click("Bağlan")
        shows("Kimin değeri gösterilsin?")
        assertEquals(emptyList<SourceLogin>(), asked)
        capture("canli-libre-kisi.png")
        click("Deniz Örnek")
        shows("187")
        shows("FreeStyle Libre · Deniz Örnek")
        shows("Son 12 saat")
        capture("canli-libre.png")
    }

    @Test fun `denenmemiş kaynak bunu yazar ve seçilen bölgeye giriş yapar`() {
        val requests = mutableListOf<SourceDraft.Request.People>()
        found = { request ->
            requests += request
            listOf("7" to "Ada Örnek", "8" to "Deniz Örnek").map { (id, name) -> AccountLogin(request.vendor, request.email, request.password, request.us, name, id) }
        }
        start()
        click("Canlı")
        click("Sensörü bağla")
        shows("Tandem Source hesabıyla, canlı değil · henüz denenmedi")
        click("Eversense")
        shows("Bu bağlantı gerçek bir hesapla henüz denenmedi")
        type("Eversense NOW e-postası", "ornek@example.com")
        type("Eversense NOW şifresi", "dogru")
        click("Türkiye ve diğer ülkeler")
        hides("Japonya")
        compose.onNodeWithText("ABD").performClick()
        capture("canli-eversense-giris.png")
        click("Bağlan")
        shows("Kimin değeri gösterilsin?")
        assertEquals(listOf(true), requests.map { it.us })
        click("Deniz Örnek")
        shows("187")
        shows("Eversense · Deniz Örnek")
        assertEquals("8", store.load()?.login?.personId)
    }

    @Test fun `Tandem kendi hesabıyla kişi sormadan bağlanır`() {
        found = { error("kişi sorulmamalı") }
        start()
        click("Canlı")
        click("Sensörü bağla")
        click("Tandem")
        shows("Tandem canlı değer vermez")
        type("Tandem Source e-postası", "ornek@example.com")
        type("Tandem Source şifresi", "dogru")
        capture("canli-tandem-giris.png")
        reply = { throw SourceException(SourceError.PUMP_CLOCK) }
        click("Bağlan")
        shows("Pompanın saati bu telefonun saatiyle uyuşmuyor")
        assertNull(store.load())
        reply = { history(123, minutesAgo = 40) }
        click("Bağlan")
        shows("Güncel değil")
    }

    @Test fun `kaynak değişince şifre silinir ve şifresiz adres kabul edilmez`() {
        start()
        click("Canlı")
        click("Sensörü bağla")
        click("Dexcom")
        type("E-posta veya kullanıcı adı", "ornek")
        type("Dexcom şifresi", "dogru")
        click("Sensör / hesap")
        click("FreeStyle Libre")
        compose.onNodeWithText("Bağlan").assertIsNotEnabled()
        click("Sensör / hesap")
        click("Nightscout")
        type("Site adresi", "http://ornek.example")
        click("Bağlan")
        shows("Site adresi geçerli değil")
        assertEquals(emptyList<SourceLogin>(), asked)
    }

    @Test fun `bağlı kaynak şifre yeniden yazılmadan düzenlenir`() {
        store.save(SavedSource(dexcom, toDiary = true))
        start()
        shows("123")
        click("Kaynağı değiştir")
        type("İsim", "Deniz")
        compose.onNodeWithContentDescription("İsim").performScrollTo()
        capture("kaynak-bagli.png")
        val real = reply
        reply = { throw SourceException(SourceError.OFFLINE) }
        click("Kaydet")
        // Yalnız ad değişti: kaynağa yeniden giriş yapılmaz, giriş ve günlüğe kaydetme seçimi kalır.
        shows("Dexcom · Deniz")
        assertEquals(Triple(dexcom, "Deniz", true), store.load()?.let { Triple(it.login, it.person, it.toDiary) })

        reply = real
        restart()
        click("Kaynağı değiştir")
        click("Bölge")
        click("Japonya")
        click("Kaydet")
        assertEquals(dexcom.copy(region = DexcomRegion.JAPAN), asked.last())
        shows("Dexcom · Deniz")

        // Başka hesaba geçerken eski şifre gönderilmez.
        click("Kaynağı değiştir")
        type("E-posta veya kullanıcı adı", "baska")
        compose.onNodeWithText("Kaydet").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Vazgeç").performClick()
        shows("Dexcom · Deniz")
    }

    @Test @Config(sdk = [36], qualifiers = "w400dp-h900dp-xhdpi", fontScale = 2.0f)
    fun `büyük yazıda bağlantı ekranı`() {
        store.save(SavedSource(dexcom))
        start()
        click("Kaynağı değiştir")
        compose.onNodeWithContentDescription("Dexcom şifresi").performScrollTo()
        capture("kaynak-buyuk-yazi.png")
    }

    @Test fun `Nightscout insülini özetlenir, listelenir ve okunamazsa şeker kalır`() {
        val now = Instant.now()
        fun ago(minutes: Long) = now.minusSeconds(minutes * 60)
        val log = InsulinLog(
            listOf(
                Bolus("b", ago(6), 0.15, null, automatic = true, extended = false, enteredBy = "Loop (sahte)"),
                Bolus("a", ago(65), 1.8, 5.0, automatic = false, extended = false, enteredBy = null),
                Bolus("c", ago(180), null, 3.0, automatic = false, extended = false, enteredBy = null),
            ),
            listOf(Basal("t", ago(4), now.plusSeconds(1560), BasalRate.UnitsPerHour(1.25))), incomplete = false, from = ago(1440), to = now,
        )
        var insulin: () -> InsulinLog = { log }
        val source = object : InsulinSource {
            override fun readings(minutes: Int) = history(123)
            override fun insulin(from: Instant, to: Instant) = insulin()
        }
        val live = LiveViewModel(store, makeSource = { source }, io = Dispatchers.Unconfined)
        compose.setContent { AppTheme { MainScreen(live, diary) } }
        click("Canlı")
        click("Sensörü bağla")
        click("Nightscout")
        type("Site adresi", "ornek.example")
        click("Bağlan")
        compose.waitForIdle()
        shows("0,15 ünite")
        shows("1,25 ünite/saat")
        click("Son 24 saatin insülin kayıtları")
        shows("1,8 ünite (5 ünite istenmişti)")
        shows("Verilen miktar bilinmiyor (3 ünite istenmişti)")
        capture("canli-insulin.png")
        compose.onNodeWithContentDescription("Geri").performClick()

        insulin = { throw SourceException(SourceError.BAD_LOGIN) }
        compose.onNodeWithContentDescription("Yenile").performClick()
        shows("insülin kayıtlarını okuma izni vermedi")
        shows("0,15 ünite")
        shows("123")
        assertNull(live.error)
    }

    private val past by lazy { CredentialStore(File(folder.root, "history"), GlucoseHistory.serializer()) { SecretKeySpec(ByteArray(32) { 7 }, "AES") } }

    @Test fun `tahmin açık gelir, dayanağı yazar ve kapatılınca kapalı kalır`() {
        store.save(SavedSource(dexcom))
        start()
        shows("sonraki 30 dakika. Kullanılan: son 20 dakikanın yönü.")
        shows("doz için kullanmayın")
        capture("tahmin.png")
        click("Tahmini seyir")
        hides("doz için kullanmayın")
        restart()
        hides("doz için kullanmayın")
        click("Tahmini seyir")
        shows("doz için kullanmayın")
    }

    @Test fun `geçmişe kaydırılınca görünen saatler yazar ve canlıya dönülür`() {
        store.save(SavedSource(dexcom))
        start()
        hides("Canlıya dön")
        compose.onNodeWithContentDescription("Canlı şeker grafiği", substring = true).performScrollTo()
        compose.onNodeWithContentDescription("Canlı şeker grafiği", substring = true).performTouchInput { repeat(3) { swipeRight(startX = width * 0.3f) } }
        compose.waitForIdle()
        click("Canlıya dön")
        hides("Canlıya dön")
    }

    @Test fun `telefonda biriken geçmiş grafikte görünür, bağlantı kesilince silinir`() {
        store.save(SavedSource(dexcom))
        past.save(GlucoseHistory(GlucoseHistory.owner(dexcom)).add(history(150, minutesAgo = 60 * 30), Instant.now()))
        val live = LiveViewModel(store, makeSource = { object : GlucoseSource { override fun readings(minutes: Int) = history(123) } }, io = Dispatchers.Unconfined, past = past)
        compose.setContent { AppTheme { MainScreen(live, diary) } }
        compose.waitForIdle()
        shows("Son 42 saat")
        // Uyarılar ve tahmin yalnız kaynağın verdiği ölçümlere bakar.
        assertEquals(144, live.readings.size)
        assertEquals(288, past.load()!!.readings.size)
        compose.runOnIdle { live.signOut() }
        assertNull(past.load())
        assertEquals(emptyList<GlucoseReading>(), live.history)
    }

    @Test fun `başka hesabın geçmişi açılışta silinir`() {
        store.save(SavedSource(dexcom))
        past.save(GlucoseHistory("baska").add(history(150), Instant.now()))
        assertEquals(emptyList<GlucoseReading>(), LiveViewModel(store, io = Dispatchers.Unconfined, past = past).history)
        assertNull(past.load())
    }

    @Test fun `Nightscout'tan iki gün bir kez istenir, Loop'un kendi tahmini adıyla gösterilir`() {
        val asked = mutableListOf<Int>()
        val source = object : LoopStatusSource {
            override fun readings(minutes: Int) = history(123).also { asked += minutes }
            override fun loopStatus(now: Instant) = LoopStatus(now, false, null, null, null, null, LoopStatus.Predicted(now, List(73) { 120.0 - it }))
        }
        store.save(SavedSource(NightscoutLogin.parse("ornek.example", "")!!))
        val live = LiveViewModel(store, makeSource = { source }, io = Dispatchers.Unconfined)
        compose.setContent { AppTheme { MainScreen(live, diary) } }
        compose.waitForIdle()
        shows("Loop'un kendi tahmini")
        assertEquals(listOf(1440, 2880), asked)
    }

    @Test fun `Loop durumu gösterilir, durunca kontrol listesi çıkar`() {
        fun ago(minutes: Long) = Instant.now().minusSeconds(minutes * 60 + 5)
        var status = LoopStatus(ago(3), false, LoopStatus.Reported(1.25, ago(3)), LoopStatus.Reported(18.0, ago(3)), ago(60 * 76), null)
        var loop: () -> LoopStatus = { status }
        val source = object : LoopStatusSource {
            override fun readings(minutes: Int) = history(123)
            override fun loopStatus(now: Instant) = loop()
        }
        store.save(SavedSource(NightscoutLogin.parse("ornek.example", "")!!))
        val live = LiveViewModel(store, makeSource = { source }, io = Dispatchers.Unconfined)
        compose.setContent { AppTheme { MainScreen(live, diary) } }
        compose.waitForIdle()
        shows("3 dakika önce")
        shows("1,25 ünite")
        shows("3 gün 4 saat")
        hides("Kontrol edin")
        compose.onNodeWithText("Set veya pod yaşı").performScrollTo()
        capture("loop.png")

        status = status.copy(lastRun = ago(25), insulin = LoopStatus.Reported(1.25, ago(25)))
        compose.onNodeWithContentDescription("Yenile").performScrollTo().performClick()
        compose.waitForIdle()
        shows("25 dakikadır Loop çalışması görünmüyor")
        shows("Güncel değil. ")
        compose.onNodeWithText("Düzelene kadar").performScrollTo()
        capture("loop-durdu.png")

        loop = { throw SourceException(SourceError.BAD_LOGIN) }
        compose.onNodeWithContentDescription("Yenile").performScrollTo().performClick()
        compose.waitForIdle()
        shows("Loop durumunu okuma izni vermedi")
        shows("123")
        assertNull(live.error)
    }

    @Test fun `gece ekranı değeri ve son saatleri gösterir, eskiyince söyler`() {
        store.save(SavedSource(dexcom))
        start()
        click("Gece ekranı")
        shows("123")
        shows("mg/dL, yükseliyor")
        shows("Bu ekran alarm vermez")
        hides("Ayarlar")
        capture("gece.png")
        click("Loş")
        reply = { history(150, minutesAgo = 20) }
        compose.mainClock.advanceTimeBy(600_000)
        shows("Güncel değil")
        hides("yükseliyor")
        capture("gece-eski.png")
        click("Kapat")
        shows("Ayarlar")
    }

    @Test @Config(sdk = [36], qualifiers = "w800dp-h360dp-land-xhdpi", fontScale = 2.0f)
    fun `gece ekranı yatayda ve büyük yazıda`() {
        store.save(SavedSource(dexcom))
        start()
        click("Gece ekranı")
        shows("123")
        capture("gece-yatay.png")
    }

    @Test fun `eski ölçüm işaretlenir ve yönü gösterilmez`() {
        store.save(SavedSource(dexcom))
        reply = { history(150, minutesAgo = 20) }
        start()
        shows("Güncel değil")
        shows("Son: 150 mg/dL, ")
        shows("20 dakika önce")
        hides("Yükseliyor")
        hides("yükseliyor")
        shows("20 dakikadır yeni ölçüm gelmedi")
        capture("canli-eski.png")
    }

    /** Üst bölüm düşük şekerde her tasarımda koyu kırmızıdır; kaydırınca altındaki koyu yazılar onun üstünde kalmamalı. */
    @Test fun `düşük şekerde kaydırınca yazıların zemini açıktır`() {
        store.save(SavedSource(dexcom))
        reply = { history(30, minutesAgo = 2) }
        start()
        shows("Düşük")
        compose.onNodeWithText("Şeker uyarıları").performScrollTo()
        compose.onNodeWithText("Şeker uyarıları").performTouchInput { swipeUp(startY = 0f, endY = -500f) }
        compose.waitForIdle()
        capture("dusuk-kaydirilmis.png")
        val screen = compose.onRoot().captureToImage().asAndroidBitmap()
        for (place in listOf(0.18, 0.27, 0.36, 0.45, 0.6)) {
            val color = screen.getPixel(6, (screen.height * place).toInt())
            assert(android.graphics.Color.luminance(color) > 0.4f) { "Zemin koyu kaldı, $place: ${Integer.toHexString(color)}" }
        }
    }

    @Test fun `bağlantı kopunca son ölçüm yaşıyla kalır`() {
        store.save(SavedSource(dexcom))
        var calls = 0
        reply = { if (calls++ == 0) history(150, minutesAgo = 14) else throw SourceException(SourceError.OFFLINE) }
        start()
        shows("14 dakika önce")
        hides("Güncel değil")
        compose.mainClock.advanceTimeBy(61_000)
        compose.waitForIdle()
        shows("Dexcom sunucusuna ulaşılamıyor")
        // Hata, sorgu aralığını beklemeden yeni bir istek başlatmaz.
        assertEquals(2, asked.size)
        shows("150")
    }

    @Test fun `reddedilen giriş kendiliğinden yeniden denenmez`() {
        store.save(SavedSource(dexcom))
        reply = { throw SourceException(SourceError.BAD_LOGIN) }
        start()
        shows("Dexcom girişi kabul etmedi")
        compose.mainClock.advanceTimeBy(600_000)
        restart()
        shows("Dexcom girişi kabul etmedi")
        shows("Veri yok")
        assertEquals(1, asked.size)
        reply = { history(123) }
        compose.onNodeWithContentDescription("Yenile").performClick()
        shows("123")
        assertNull(store.load()?.rejected)
    }

    @Test fun `kilit ekranı kartı açılır, eksik izni gösterir ve kapanır`() {
        store.save(SavedSource(dexcom))
        val real = LiveUpdates.openStore
        LiveUpdates.openStore = { store }
        try {
            val app = org.robolectric.RuntimeEnvironment.getApplication()
            org.robolectric.Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
            start()
            click("Göstermeyi aç")
            assert(LiveUpdates.isOn(app))
            shows("Pil kısıtlaması açık")
            compose.onNodeWithText("Kısıtlamayı kaldır").performScrollTo()
            capture("kilit-karti.png")
            click("Göstermeyi kapat")
            assertFalse(LiveUpdates.isOn(app))
            shows("Telefona bakan herkes")

            // Uyarılar arka plan yenilemesini de açar; yenileme kapanınca onlar da kapanır.
            click("Uyarıları aç")
            assert(Alerts.isOn(app) && LiveUpdates.isOn(app))
            click("80")
            click("20 dk")
            assertEquals(AlertSettings(80, 20), Alerts.settings(app))
            // Uyku profili ayrı ayarlanır; seçilen profil süresiyle birlikte görünür.
            click("Uyku ayarları")
            shows("Bu profili henüz değiştirmediniz")
            click("Uyku saatlerini ekle")
            click("70")
            val profiles = Alerts.profiles(app)
            assertEquals(70, profiles.settings(AlertProfile.SLEEP).low)
            assertEquals(80, profiles.settings(AlertProfile.DAY).low)
            assertEquals("23:00", "${profiles.hours[AlertProfile.SLEEP]!!.from}")
            click("Saatleri sil")
            click("Spor")
            assertEquals(AlertProfile.SPORT, Alerts.profiles(app).active(java.time.Instant.now()).profile)
            shows("Geçerli profil: Spor, saat")
            compose.onNodeWithText("Şimdi başka profile geç").performScrollTo()
            capture("uyari-profili.png")
            click("Süreyi beklemeden bitir")
            assertEquals(null, Alerts.profiles(app).chosen)
            compose.onNodeWithText("Uyarıları kapat").performScrollTo()
            capture("uyari-karti.png")
            click("Göstermeyi kapat")
            assertFalse(Alerts.isOn(app))
        } finally {
            LiveUpdates.openStore = real
        }
    }

    @Test fun `grafik çizgisi veri boşluğunda kesilir`() {
        fun sizes(vararg minutes: Int) = segments(minutes.map { PlotPoint(it / 60f, 100) }).map { it.size }
        assertEquals(listOf(3, 2, 1), sizes(0, 5, 10, 25, 30, 60))
        // Tek eksik ölçüm (10 dakika) ve 11 dakika çizgiyi kesmez, iki eksik keser.
        assertEquals(listOf(4, 1), sizes(0, 5, 15, 20, 35))
        assertEquals(listOf(4, 2), sizes(1200, 1205, 1210, 1221, 1233, 1238))
        // Seyrek ölçen sensörün noktaları da birleşir.
        assertEquals(listOf(4, 2), sizes(0, 15, 30, 45, 90, 105))
        assertEquals(listOf(1), sizes(3))
        assertEquals(emptyList<Int>(), sizes())
    }

    @Test fun `kayıt bozuksa veya anahtar değiştiyse giriş istenir`() {
        store.save(SavedSource(dexcom))
        assertNull(CredentialStore(file, SavedSource.serializer()) { SecretKeySpec(ByteArray(32) { 8 }, "AES") }.load())
        file.writeBytes(byteArrayOf(1, 2, 3))
        assertNull(store.load())
    }

    @Test fun `artı düğmesi canlı sekmesinden bugüne kayıt formu açar`() {
        store.save(SavedSource(dexcom))
        start()
        diary.load("2026-12-22")
        compose.add("Öğün")
        shows("Ne yendi?")
        assertEquals("2026-12-23" to "14:00", diary.draft!!.date to diary.draft!!.time)
        // Form açıkken sekmeler görünmez.
        compose.onNodeWithContentDescription("Kayıt ekle").assertDoesNotExist()
    }

    @Test @Config(sdk = [36], qualifiers = "w400dp-h900dp-night-xhdpi")
    fun `koyu tema görüntüsü`() {
        store.save(SavedSource(dexcom))
        start()
        shows("123")
        capture("canli-koyu.png")
    }

    @Test @Config(sdk = [36], qualifiers = "w400dp-h900dp-xhdpi", fontScale = 2.0f)
    fun `büyük yazı görüntüsü`() {
        store.save(SavedSource(dexcom))
        start()
        shows("123")
        capture("canli-buyuk-yazi.png")
    }
}
