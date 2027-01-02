package org.bakimgunlugu.app

import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.inputmethod.EditorInfo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import org.bakimgunlugu.core.Basis
import org.bakimgunlugu.core.CareEvent
import org.bakimgunlugu.core.DayView
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryLogin
import org.bakimgunlugu.core.DiaryProblem
import org.bakimgunlugu.core.Entry
import org.bakimgunlugu.core.FoodTable
import org.bakimgunlugu.core.FoodUnit
import org.bakimgunlugu.core.FrequentMeal
import org.bakimgunlugu.core.Gap
import org.bakimgunlugu.core.LabelDraft
import org.bakimgunlugu.core.LabelWord
import org.bakimgunlugu.core.OwnFood
import org.bakimgunlugu.core.PhotoItem
import org.bakimgunlugu.core.PhotoResult
import org.bakimgunlugu.core.PhotoService
import org.bakimgunlugu.core.SavedSource
import org.bakimgunlugu.core.Source
import org.bakimgunlugu.core.Summary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val PASSWORD = "uzun deneme sifresi"
private const val CODE = "ABCDEFGHJKLMNP23"
private val signedOut get() = DiaryException(DiaryProblem.SIGNED_OUT, "Oturum kapandı. Yeniden giriş yapın.")

/** Bellekteki sahte günlük sunucusu; oturum her bağlantıda ayrıdır. */
private class Server {
    val entries = linkedMapOf<String, Entry>()
    val ownFoods = linkedMapOf<String, OwnFood>()
    var sessions = mutableSetOf<Any>()
    var password = PASSWORD
    var signIns = 0
    var loseReply = false

    fun open() = object : FakeDiary() {
        private fun check() { if (this !in sessions) throw signedOut }
        override fun signIn(password: String) {
            signIns++
            if (password != this@Server.password) throw DiaryException(DiaryProblem.WRONG_PASSWORD, "Şifre yanlış.")
            sessions += this
        }
        override fun signOut() { sessions -= this }
        override fun day(day: String): DayView {
            check()
            val date = if (day == "today") "2026-12-23" else day
            val bolus = entries.values.mapNotNull { it.units }.takeIf { it.isNotEmpty() }?.sum()
            return DayView(date, "2026-12-23", "2026-12-23T18:30:00+03:00", Summary(total = bolus, bolus = bolus, gaps = listOf(Gap("BASAL_HOLE"))), entries.filter { it.value.effectiveAt.startsWith(date) }.map { (id, e) ->
                CareEvent(e.type, id, id, Source("manual", "Elle giriş"), e.effectiveAt, e.effectiveAt, "verified", value = e.glucoseMgDl?.toInt(),
                    name = e.mealName, consumedCarbsG = e.carbsG, delivery = if (e.type == "insulin") e.delivery ?: "bolus" else null,
                    status = if (e.type == "insulin") "completed" else null, deliveredUnits = e.units, countedUnits = e.units, editable = true)
            })
        }
        override fun saveEntry(id: String, entry: Entry) {
            check()
            entries[id] = entry
            if (loseReply) throw DiaryException(DiaryProblem.OTHER, "Kaydedildiği doğrulanamadı.")
        }
        override fun deleteEntry(id: String) {
            check()
            entries -= id
        }
        override fun frequentMeals() = listOf(FrequentMeal("Yulaf ezmesi", 42.0, 9), FrequentMeal("Simit", null, 2))
        override fun foods(): FoodTable {
            check()
            return FoodTable(PhotoService.TEST, 0.15, 0.35, Json { ignoreUnknownKeys = true }.decodeFromString(File("../../contract/foods.json").readText()))
        }
        override fun saveFood(id: String, food: OwnFood) {
            check()
            ownFoods[id] = food
        }
        override fun deleteFood(id: String) {
            check()
            ownFoods -= id
        }
        override fun readPhoto(jpeg: ByteArray): PhotoResult {
            check()
            return PhotoResult(true, listOf(PhotoItem("pilav", "Pirinç pilavı", 170.0, 28.0, 0.3), PhotoItem("cacik", "Cacık", 180.0, 4.0, 0.3)))
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w400dp-h3600dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PersonalDiaryTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    private val server = Server()
    private val store by lazy { CredentialStore(File(folder.root, "diary"), DiaryLogin.serializer()) { SecretKeySpec(ByteArray(32) { 7 }, "AES") } }
    private var model by mutableStateOf<DayViewModel?>(null)

    private fun newModel() = DayViewModel(store, object : FakeDiary() { override fun day(day: String) = expected("2026-12-23") },
        makeDiary = { server.open() }, clock = { Instant.parse("2026-12-23T15:30:20Z") }, io = Dispatchers.Unconfined)

    private val live by lazy { LiveViewModel(CredentialStore(File(folder.root, "source"), SavedSource.serializer()) { error("kullanılmaz") }) }

    private fun start() {
        model = newModel()
        compose.setContent { AppTheme { model?.let { key(it) { MainScreen(live, it) } } } }
    }

    private fun restart() {
        compose.runOnIdle { model = newModel() }
        compose.waitForIdle()
    }

    private fun shows(text: String) = compose.onAllNodesWithText(text, substring = true).onFirst().assertExists()
    private fun hides(text: String) = compose.onAllNodesWithText(text, substring = true).assertCountEquals(0)
    private fun click(text: String) {
        compose.onNode((hasText(text, substring = true) or hasContentDescription(text)) and hasClickAction() and hasSetTextAction().not()).performClick()
        compose.waitForIdle()
    }
    /** Ekranın altında kalan düğmeyi görünür yapar. */
    private fun reach(text: String) {
        compose.onNode(hasText(text, substring = true) and hasClickAction()).performScrollTo()
        compose.waitForIdle()
    }
    private fun type(label: String, text: String) {
        compose.onNode(hasContentDescription(label, substring = true) and hasSetTextAction()).performTextReplacement(text)
        compose.waitForIdle()
    }
    private fun open(spoken: String) {
        compose.onNode(hasClickAction() and hasAnyDescendant(hasContentDescription(spoken, substring = true)), useUnmergedTree = true).performClick()
        compose.waitForIdle()
    }

    private fun connect(keep: Boolean = false) {
        click("Kişisel günlüğe bağlan")
        click("Adresi kendim yazacağım")
        type("Adres", "192.168.1.20")
        type("Güvenlik kodu", "abcd-efgh-jklm-np23")
        type("Günlüğün şifresi", PASSWORD)
        if (keep) click("Şifreyi bu telefonda sakla")
        click("Bağlan")
        shows("Kişisel günlük, 23 Aralık 18:30 itibarıyla")
    }

    /** Klavye harfleri ekran çizilmeden art arda gönderebilir; form her harfte yeniden çizilse de yazı eksilmemeli. */
    @Test fun `hızlı yazılan öğün adında harf kaybolmaz`() {
        start()
        connect()
        compose.add("Öğün")
        val field = compose.onNode(hasContentDescription("Ne yendi?") and hasSetTextAction())
        field.performClick()
        compose.waitForIdle()
        val view = (field.fetchSemanticsNode().root as ViewRootForTest).view
        compose.mainClock.autoAdvance = false
        val keyboard = compose.runOnUiThread { view.onCreateInputConnection(EditorInfo())!! }
        "Mercimek çorbası".forEachIndexed { i, letter ->
            compose.runOnUiThread { keyboard.commitText(letter.toString(), 1) }
            if (i % 3 == 2) compose.mainClock.advanceTimeByFrame()
        }
        assertEquals("Mercimek çorbası", compose.runOnUiThread { model!!.draft!!.mealName })
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        field.assert(hasText("Mercimek çorbası"))
    }

    @Test fun `bağlanır, öğün, şeker ve insülin ekler`() {
        start()
        shows("Örnek veri.")
        click("Kişisel günlüğe bağlan")
        shows("yeni aile daveti isteyin")
        capture("gunluk-baglan.png")
        click("Vazgeç")
        connect()
        hides("Örnek veri")
        assertEquals(DiaryLogin("192.168.1.20:8443", CODE), store.load())

        compose.add("Öğün")
        shows("18:30")
        click("Kaydet")
        shows("Ne yendiğini yazın.")
        type("Ne yendi?", "Mercimek çorbası")
        type("Karbonhidrat", "22,5")
        capture("gunluk-kayit-formu.png")
        click("Kaydet")
        shows("Kaydedildi: 23 Aralık 18:30, Öğün: Mercimek çorbası, 22,5 g karbonhidrat.")

        compose.add("Şeker")
        type("Parmak ucu", "112")
        click("Kaydet")
        compose.add("İnsülin")
        type("Verilen doz", "2,5")
        click("Kaydet")
        shows("Kaydedildi: 23 Aralık 18:30, Elle girilen bolus, 2,5 ünite verildi.")
        capture("gunluk-kisisel.png")
        assertEquals(listOf(
            Entry("meal", "2026-12-23T18:30:00+03:00", mealName = "Mercimek çorbası", carbsG = 22.5),
            Entry("fingerstick", "2026-12-23T18:30:00+03:00", glucoseMgDl = 112.0),
            Entry("insulin", "2026-12-23T18:30:00+03:00", units = 2.5),
        ), server.entries.values.toList())
    }

    @Test fun `sık yenen öğün ve beş dakikalık düğmeler formu doldurur`() {
        start()
        connect()
        compose.add("Öğün")
        click("Kahvaltı")
        assertEquals("Kahvaltı", model!!.draft!!.mealName)
        // Miktarı bilinmeyen öğün önceki miktarı bırakmaz.
        type("Karbonhidrat", "10")
        click("Simit, miktar yok")
        assertEquals("", model!!.draft!!.carbs)
        click("Yulaf ezmesi, 42 g")
        compose.onNodeWithContentDescription("5 dakika ileri").assertIsNotEnabled()
        click("5 dakika geri")
        click("5 dakika geri")
        compose.onNodeWithContentDescription("5 dakika ileri").assertIsEnabled()
        capture("gunluk-sik-yenen.png")
        click("Kaydet")
        assertEquals(Entry("meal", "2026-12-23T18:20:00+03:00", mealName = "Yulaf ezmesi", carbsG = 42.0), server.entries.values.single())
    }

    @Test fun `karbonhidrat tahmini formu doldurur, kaydı kullanıcı onaylar`() {
        start()
        connect()
        compose.add("Öğün")
        click("Yiyecek seç, karbonhidratı hesapla")
        shows("fotoğrafa bakılmaz")
        compose.runOnIdle { model!!.readPhoto { null } }
        shows("Fotoğraf açılamadı")
        val photo = ByteArrayOutputStream().also { Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 80, it) }
        compose.runOnIdle { model!!.readPhoto { photo.toByteArray() } }
        shows("uydurmadır")
        click("Cacık: çıkar")
        type("Listeden yiyecek", "ekmek")
        click("Beyaz ekmek: ekle")
        shows("≈ 60 g, 41–79 g arası olabilir")
        // İkinci yiyecek başlıklardan bulunur, porsiyonu seçilip eklenir.
        reach("Meyve")
        click("Meyve")
        capture("yiyecek-listesi.png")
        reach("Kivi")
        click("Kivi")
        click("Artır")
        shows("14 g karbonhidrat")
        shows("Miktar: adet (75 g)")
        capture("yiyecek-miktari.png")
        click("Öğüne ekle")
        shows("≈ 74 g, 51–96 g arası olabilir")
        capture("karbonhidrat-tahmini.png")
        click("Tahmini forma yaz")
        shows("Test verisi, gerçek öğün değil.")
        // Yeniden açılınca seçilenler durur ve düzeltilir; öğün adı da değişir.
        click("Seçilen yiyecekleri düzelt")
        click("Kivi: çıkar")
        click("Tahmini forma yaz")
        assertEquals(0, server.entries.size)
        click("Kaydet")
        assertEquals(Entry("meal", "2026-12-23T18:30:00+03:00", mealName = "Pirinç pilavı, Beyaz ekmek", carbsG = 60.0), server.entries.values.single())
    }

    @Test fun `etiketten okunan besin onaylanınca eklenir ve kaydedilir`() {
        start()
        connect()
        compose.add("Öğün")
        click("Yiyecek seç, karbonhidratı hesapla")
        click("Paketli besinin etiketini oku")
        compose.runOnIdle { model!!.readLabel { null } }
        shows("Fotoğraf okunamadı")

        // Uydurma etiket; porsiyon sütunundaki değer okunamamıştır.
        val rows = listOf(listOf("Besin öğeleri" to 20f, "100 g" to 420f, "Porsiyon (25 g)" to 560f), listOf("Şekerler" to 20f, "21 g" to 420f, "5,3 g" to 560f), listOf("Karbonhidrat" to 20f, "62 g" to 420f))
        val image = Bitmap.createBitmap(800, 240, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image).apply { drawColor(Color.WHITE) }
        val paint = Paint().apply { textSize = 30f; isAntiAlias = true }
        val words = rows.flatMapIndexed { i, row ->
            row.map { (text, x) ->
                val y = 60f + i * 60
                canvas.drawText(text, x, y, paint)
                LabelWord(text, x.toDouble(), y - 10.0, x + paint.measureText(text).toDouble(), y - 10.0, 24.0)
            }
        }
        compose.runOnIdle { model!!.readLabel { LabelPhoto(words, image) } }
        shows("Okunan satır: \"Karbonhidrat 62 g\"")
        assertEquals(LabelDraft("", "62", Basis.PER100, "25", FoodUnit.G), model!!.meal!!.label!!.draft)
        click("Etiketle karşılaştırdım, ekle")
        shows("Besinin adını yazın.")
        assertEquals(0, server.ownFoods.size)
        type("Besinin adı", "Yulaflı bisküvi")
        // Kişi okunanı düzeltebilir; şekerden az karbonhidrat uyarır.
        type("Etiketteki karbonhidrat", "12")
        shows("Etiketteki şeker bu sayıdan fazla")
        type("Etiketteki karbonhidrat", "62,5")
        hides("Etiketteki şeker bu sayıdan fazla")
        capture("besin-etiketi.png")
        click("Etiketle karşılaştırdım, ekle")
        assertEquals(listOf(OwnFood("Yulaflı bisküvi", 62.5, 25.0, FoodUnit.G)), server.ownFoods.values.toList())
        shows("≈ 16 g, 13–19 g arası olabilir")
        shows("Besinlerim")
        capture("besinlerim.png")
        click("Yulaflı bisküvi: listeden sil")
        click("Evet, sil")
        assertEquals(0, server.ownFoods.size)
        hides("Besinlerim")
        click("Tahmini forma yaz")
        assertEquals("16", model!!.draft!!.carbs)
    }

    @Test fun `yan veya ters çekilen etiketin yönü yazıdan bulunur`() {
        fun word(x: Double, y: Double) = listOf(LabelWord("a", 0.0, 0.0, x, y, 10.0))
        assertEquals(listOf(0, 1, 2, 3, 0), listOf(word(50.0, 5.0), word(3.0, 50.0), word(-50.0, 0.0), word(0.0, -50.0), emptyList()).map(::quarterTurns))
    }

    /** Kitaplık güncellenince gönderen başka bir adla geri gelebilir. */
    @Test @Suppress("DEPRECATION") fun `yazı tanıma kitaplığının istatistik göndereni uygulamada yoktur`() {
        val app = RuntimeEnvironment.getApplication()
        val services = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_SERVICES or PackageManager.GET_META_DATA).services.orEmpty()
        assert(services.any { "mlkit" in it.name })
        assertEquals(emptyList<String>(), services.filter { s -> s.metaData?.keySet().orEmpty().any { it.startsWith("backend:") } }.map { it.name })
    }

    @Test fun `uzun etkili insülin ayrı kaydedilir, düzeltirken türü korunur`() {
        start()
        connect()
        compose.add("İnsülin")
        click("Uzun etkili")
        type("Verilen doz", "14")
        capture("uzun-etkili.png")
        click("Kaydet")
        shows("Kaydedildi: 23 Aralık 18:30, Uzun etkili insülin, 14 ünite verildi.")
        open("18:30, Uzun etkili insülin")
        click("Düzelt veya sil")
        type("Verilen doz", "15")
        click("Kaydet")
        assertEquals(Entry("insulin", "2026-12-23T18:30:00+03:00", units = 15.0, delivery = "longActing"), server.entries.values.single())
    }

    @Test fun `kaydı düzeltir ve siler`() {
        server.entries["a"] = Entry("insulin", "2026-12-23T12:00:00+03:00", units = 2.0)
        start()
        connect()
        open("12:00, Elle girilen bolus")
        click("Düzelt veya sil")
        type("Verilen doz", "3")
        click("Kaydet")
        assertEquals(mapOf("a" to Entry("insulin", "2026-12-23T12:00:00+03:00", units = 3.0)), server.entries.toMap())
        open("12:00, Elle girilen bolus, 3 ünite")
        click("Düzelt veya sil")
        click("Kaydı sil")
        assertEquals(1, server.entries.size)
        click("Evet, sil")
        shows("Kayıt silindi.")
        assertEquals(0, server.entries.size)
    }

    @Test fun `yanıt kaybolunca yeniden kaydetmek ikinci kayıt oluşturmaz`() {
        start()
        connect()
        compose.add("Öğün")
        type("Ne yendi?", "Elma")
        server.loseReply = true
        click("Kaydet")
        shows("Kaydedildiği doğrulanamadı")
        server.loseReply = false
        click("Kaydet")
        shows("Kaydedildi:")
        assertEquals(1, server.entries.size)
    }

    @Test fun `oturum kapanınca yazılanlar kaybolmaz`() {
        start()
        connect()
        compose.add("Öğün")
        type("Ne yendi?", "Elma")
        server.sessions.clear()
        click("Kaydet")
        shows("Oturum kapandı")
        shows("Yazdığınız kayıt henüz kaydedilmedi")
        type("Günlüğün şifresi", "yanlış şifre")
        click("Giriş yap")
        shows("Şifre yanlış.")
        type("Günlüğün şifresi", PASSWORD)
        click("Giriş yap")
        shows("Elma")
        click("Kaydet")
        assertEquals("Elma", server.entries.values.single().mealName)
    }

    @Test fun `saklanmayan şifre yeniden sorulur, saklanan sorulmaz`() {
        start()
        connect()
        restart()
        shows("Sunucu: 192.168.1.20:8443")
        hides("Teyitli insülin")
        type("Günlüğün şifresi", PASSWORD)
        click("Şifreyi bu telefonda sakla")
        click("Giriş yap")
        restart()
        shows("Kişisel günlük, 23")

        // Şifre değiştiyse eskisi yalnız bir kez denenir; sunucu girişi kilitlemesin.
        server.password = "yeni şifre"
        server.sessions.clear()
        val before = server.signIns
        restart()
        shows("Şifre yanlış.")
        assertEquals(before + 1, server.signIns)
        assertNull(store.load()!!.password)
    }

    @Test fun `çıkış şifreyi, bağlantıyı kaldırmak her şeyi siler`() {
        start()
        connect(keep = true)
        assertEquals(PASSWORD, store.load()!!.password)
        click("Çıkış yap")
        assertEquals(0, server.sessions.size)
        assertEquals(DiaryLogin("192.168.1.20:8443", CODE), store.load())
        hides("Teyitli insülin")
        click("Bağlantıyı kaldır")
        click("Kaldır")
        shows("Örnek veri.")
        assertNull(store.load())
    }

    private fun capture(name: String) {
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        File("build/screenshots").apply { mkdirs() }.resolve(name).outputStream()
            .use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
