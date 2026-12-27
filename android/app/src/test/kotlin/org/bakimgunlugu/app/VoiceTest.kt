package org.bakimgunlugu.app

import android.Manifest
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import java.io.File
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import org.bakimgunlugu.core.DayView
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryProblem
import org.bakimgunlugu.core.Entry
import org.bakimgunlugu.core.EntryType
import org.bakimgunlugu.core.Me
import org.bakimgunlugu.core.SavedSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Telefonun içindeki tanımanın yerine geçer. */
private class FakeEars(private val state: SpeechState = SpeechState.READY) : Ears {
    private var end: ((String?, String?) -> Unit)? = null
    var listening = 0
    override fun check(onState: (SpeechState) -> Unit) = onState(state)
    override fun download(onState: (SpeechState) -> Unit) = onState(SpeechState.READY)
    override fun listen(onPartial: (String) -> Unit, onEnd: (String?, String?) -> Unit) { listening++; end = onEnd }
    override fun stop() {}
    override fun close() {}
    fun says(text: String) = end!!(text, null)
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w400dp-h2400dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VoiceTest {
    @get:Rule val compose = createComposeRule()
    private val saved = mutableListOf<Entry>()
    private val ears = FakeEars()
    private val sample = object : FakeDiary() {
        override fun day(day: String): DayView = expected(if (day == "today") "2026-12-23" else day)
        override fun saveEntry(id: String, entry: Entry) { saved += entry }
        override fun care() = error("bu testte okunmaz")
    }
    private val diary = sampleModel(sample)

    @Before
    fun allow() = shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.RECORD_AUDIO)

    private fun start(hear: Ears? = ears, model: DayViewModel = diary) {
        val live = LiveViewModel(CredentialStore(File("yok"), SavedSource.serializer()) { error("kullanılmaz") })
        compose.setContent { CompositionLocalProvider(LocalEars provides { hear }) { AppTheme { MainScreen(live, model) } } }
        compose.waitForIdle()
    }
    private fun click(text: String) {
        compose.onNode(hasText(text) and hasClickAction()).also { runCatching { it.performScrollTo() } }.performClick()
        compose.waitForIdle()
    }
    private fun tool(text: String) {
        compose.onAllNodes(hasText(text) and hasClickAction()).onFirst().performClick()
        compose.waitForIdle()
    }
    private fun say(text: String) {
        compose.runOnIdle { ears.says(text) }
        compose.waitForIdle()
    }
    private fun write(text: String) {
        compose.onNode(hasContentDescription("Söylenen veya yazılan komut") and hasSetTextAction()).performTextReplacement(text)
        click("Uygula")
    }
    private fun capture(name: String) {
        val image = compose.onAllNodes(isRoot()).onFirst().captureToImage().asAndroidBitmap()
        File("build/screenshots").apply { mkdirs() }.resolve(name).outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun shows(text: String) = compose.onAllNodesWithText(text, substring = true).onFirst().assertExists()

    @Test @Config(qualifiers = "w400dp-h880dp-xhdpi") fun `söylenen doz forma yazılır, Kaydet'e basılmadan kaydedilmez`() {
        start()
        tool("Sesli komut")
        assertEquals(1, ears.listening)
        say("20 dakika önce 4 ünite insülin yaptım")
        shows("Söylenen: \"20 dakika önce 4 ünite insülin yaptım\"")
        shows("Anlaşılan: Hızlı etkili insülin, 4 ünite, saat 13:40. Türü söylenmedi, hızlı etkili seçildi. Uzun etkiliyse değiştirin. Henüz kaydedilmedi.")
        assertEquals(emptyList<Entry>(), saved)
        capture("ses-form.png")
        click("Kaydet")
        assertEquals(listOf(Entry("insulin", "2026-12-23T13:40:00+03:00", units = 4.0)), saved)
    }

    /** Gerçek telefonda örnek sunucu yoktur: "+" ve sesli komut nedenini söyler, uyarı bağlanma formunu açar. */
    @Test fun `günlüğe bağlanılmamışsa artı düğmesi ve ses nedenini söyler`() {
        start(hear = null, model = sampleModel(object : FakeDiary() {
            override fun day(day: String) = throw DiaryException(DiaryProblem.OTHER, "Sunucuya ulaşılamadı.")
        }))
        shows("Veri alınamadı")
        tool("Sesli komut")
        listOf("4 ünite insülin yaptım", "egzersiz ekle").forEach {
            write(it)
            shows("Önce Günlük sekmesinden kişisel günlüğe bağlanın.")
        }
        compose.onNodeWithContentDescription("Kapat").performClick()
        listOf("Canlı", "Günlük").forEach { tab ->
            click(tab)
            compose.onNodeWithContentDescription("Kayıt ekle").performClick()
            shows("Önce kişisel günlüğe bağlanın")
            if (tab == "Canlı") compose.onNode(isDialog()).captureToImage().asAndroidBitmap().let { image ->
                File("build/screenshots").apply { mkdirs() }.resolve("arti-baglanti.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            compose.onNodeWithText("Ne eklenecek?").assertDoesNotExist()
            if (tab == "Canlı") click("Vazgeç")
        }
        compose.onNode(hasText("Kişisel günlüğe bağlan") and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        compose.waitForIdle()
        compose.onNode(hasContentDescription("Adres", substring = true) and hasSetTextAction()).assertExists()
    }

    @Test fun `emin olunmayan doz boş kalır, elle değişince bildirim kalkar`() {
        start()
        tool("Sesli komut")
        say("3 ya da 4 ünite yaptım")
        assertEquals(listOf(EntryType.INSULIN, ""), diary.draft!!.let { listOf(it.type, it.units) })
        shows("Miktardan emin olunamadı, boş bırakıldı.")
        compose.runOnIdle { diary.change(diary.draft!!.copy(units = "3")) }
        assertNull(diary.heard)
    }

    @Test fun `açık formda seçili insülin türü söylenen doza geçmez`() {
        start()
        compose.add("İnsülin")
        click("Uzun etkili")
        click("Sesle doldur")
        say("4 ünite yaptım")
        shows("Türü söylenmedi, hızlı etkili seçildi.")
        click("Sesle doldur")
        say("Lantus 14 ünite yaptım")
        shows("Anlaşılan: Uzun etkili insülin, 14 ünite")
        click("Kaydet")
        assertEquals(listOf("longActing" to 14.0), saved.map { it.delivery to it.units })
    }

    @Test fun `açık form sesle doldurulur`() {
        start()
        compose.add("Öğün")
        click("Sesle doldur")
        say("şekerim 112")
        assertEquals(listOf(EntryType.FINGERSTICK, "112"), diary.draft!!.let { listOf(it.type, it.glucose) })
        click("Sesle doldur")
        say("hava güzel")
        shows("\"hava güzel\" kayıt olarak anlaşılamadı.")
        assertEquals("112", diary.draft!!.glucose)
        assertEquals(emptyList<Entry>(), saved)
    }

    @Test @Config(qualifiers = "w400dp-h880dp-xhdpi") fun `cihazda tanıma yoksa mikrofon kapalıdır, komut yazılır ve soru yanıtlanır`() {
        start(hear = null)
        tool("Sesli komut")
        shows("Bu telefon konuşmayı kendi içinde tanıyamıyor.")
        compose.onNodeWithText("Konuş").assertDoesNotExist()
        write("şekerim kaç")
        shows("Son şeker 176 mg/dL, sensör, saat 13:55, 5 dakika önce.")
        write("pompa 3 ünite verdi")
        shows("Pompanın verdiği doz elle kaydedilmez")
        write("lahana")
        shows("Bu komut anlaşılamadı.")
        shows("Neler söyleyebilirim?")
        write("dünü göster")
        shows("Dün")
        shows("22 Aralık Salı")
    }

    @Test fun `izin verilmezse mikrofon açılmaz`() {
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.RECORD_AUDIO)
        start()
        tool("Sesli komut")
        assertEquals(0, ears.listening)
    }

    @Test fun `paylaşılmayan bölüm ve tür açılmaz`() {
        val limited = DayViewModel(
            CredentialStore(File("yok"), org.bakimgunlugu.core.DiaryLogin.serializer()) { error("kullanılmaz") },
            object : FakeDiary() {
                override fun day(day: String) = expected("2026-12-23")
                override fun me() = Me("x", "Teyze", "Geçici refakatçi", false, listOf("glucose", "write"), "2026-12-25T18:30:00+03:00")
            }, io = Dispatchers.Unconfined,
        )
        start(hear = null, model = limited)
        tool("Sesli komut")
        write("3 ünite insülin yaptım")
        shows("Bu kayıt türünü ekleme izniniz yok.")
        assertNull(limited.draft)
        write("raporu aç")
        shows("Bu bölüm sizinle paylaşılmadı.")
        write("bugün kaç karbonhidrat yedim")
        shows("Bu bilgi sizinle paylaşılmadı.")
    }

    @Test @Config(qualifiers = "w400dp-h880dp-xhdpi") fun `ayarlar saklanır ve ekrana uygulanır`() {
        start()
        tool("Ayarlar")
        val context = RuntimeEnvironment.getApplication()
        assertEquals(EasePrefs(), Ease.read(context))
        listOf("Yüksek karşıtlık", "Büyük düğmeler", "Yanıtları sesli oku").forEach { label ->
            compose.onNode(hasText(label) and isToggleable()).performScrollTo().assertIsOff().performClick().assertIsOn()
        }
        compose.onNodeWithContentDescription("Kapat").performScrollTo().assertHeightIsAtLeast(androidx.compose.ui.unit.Dp(58f))
        // Yazı boyutu ekranı yeniden kurar; testin içeriği bundan sonra yoktur.
        click("Daha büyük")
        assertEquals(EasePrefs(150, contrast = true, big = true, speak = true), Ease.read(context))
        assertEquals(1.5f, Ease.configuration(context)!!.fontScale)
        assertEquals(62f, tall(48).value)
        assertEquals(listOf(2f, 1.75f, 2.5f), listOf(Ease.fontScale(1.3f, 175), Ease.fontScale(1f, 175), Ease.fontScale(2.5f, 125)))
    }

    // Alttan açılan pencerenin görüntüsü testte alınamaz; içeriği tek başına çizilir.
    private fun page(content: @Composable () -> Unit) = compose.setContent {
        CompositionLocalProvider(LocalEars provides { ears }) {
            AppTheme { Surface { Column(Modifier.fillMaxSize().padding(20.dp), Arrangement.spacedBy(16.dp)) { content() } } }
        }
    }

    @Test @Config(qualifiers = "w400dp-h880dp-xhdpi") fun `ses ekranı`() {
        page { Heading("Sesli komut"); VoicePanel({ "Son şeker 176 mg/dL, sensör, saat 13:55, 5 dakika önce." }) { _, _ -> null } }
        say("şekerim kaç")
        shows("5 dakika önce.")
        capture("ses.png")
    }

    @Test @Config(qualifiers = "w400dp-h880dp-xhdpi") fun `ayar ekranı`() {
        page { Heading("Ayarlar"); SettingsPanel({}, {}) }
        capture("ayarlar.png")
    }

    @Test @Config(qualifiers = "w400dp-h880dp-night-xhdpi") fun `yüksek karşıtlık, büyük düğmeler`() {
        val context = RuntimeEnvironment.getApplication()
        Ease.change(context, EasePrefs(contrast = true, big = true))
        start()
        capture("yuksek-karsitlik.png")
    }
}
