package org.bakimgunlugu.app

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import java.io.File
import java.time.Instant
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import org.bakimgunlugu.core.GlucoseReading
import org.bakimgunlugu.core.GlucoseSource
import org.bakimgunlugu.core.SavedSource
import org.bakimgunlugu.core.Trend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Gerçek telefondaki ilk açılış: ne sensör ne günlük bağlı, örnek sunucu yok. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w400dp-h880dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SetupScreenTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()
    private val context get() = RuntimeEnvironment.getApplication()

    private fun start(firstRun: Boolean = true) {
        val live = LiveViewModel(
            CredentialStore(File(folder.root, "source"), SavedSource.serializer()) { SecretKeySpec(ByteArray(32) { 7 }, "AES") },
            makeSource = { object : GlucoseSource { override fun readings(minutes: Int) = listOf(GlucoseReading(Instant.now().minusSeconds(65), 123, Trend.FLAT)) } },
            io = Dispatchers.Unconfined,
        )
        val diary = sampleModel(null)
        compose.setContent { AppTheme { MainScreen(live, diary, firstRun = firstRun) } }
        compose.waitForIdle()
    }

    private fun shows(text: String) = compose.onAllNodesWithText(text, substring = true).onFirst().assertExists()
    private fun hides(text: String) = compose.onAllNodesWithText(text, substring = true).assertCountEquals(0)
    private fun click(text: String) {
        val node = (hasText(text) or hasContentDescription(text)) and hasClickAction()
        val scrolled = node and hasAnyAncestor(hasScrollAction())
        if (compose.onAllNodes(scrolled).fetchSemanticsNodes().isNotEmpty()) compose.onAllNodes(scrolled).onFirst().performScrollTo()
        compose.onAllNodes(node).onFirst().performClick()
        compose.waitForIdle()
    }
    private fun capture(name: String) {
        val image = compose.onAllNodes(isRoot()).onFirst().captureToImage().asAndroidBitmap()
        File("build/screenshots").apply { mkdirs() }.resolve(name).outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `rehber geçilir ve boş ekranlar yol gösterir`() {
        start()
        shows("Bakım Günlüğü'ne hoş geldiniz")
        capture("rehber-1.png")
        assertFalse(Setup.guideSeen(context))
        click("Kurulumu geç")
        assertTrue(Setup.guideSeen(context))
        shows("Sensör bağlı değil")
        capture("ilk-canli.png")
        // Olmayan örnek sunucu aranmaz; hata yerine ne yapılacağı yazar.
        for ((tab, about) in listOf("Günlük" to "gün gün burada görünür", "Rapor" to "Hedef aralıkta geçen süre", "Bakım" to "acil durum kartı burada")) {
            click(tab)
            shows(about)
            shows("Günlük bağlı değil")
            hides("Veri alınamadı")
            hides("Yükleniyor")
        }
        capture("ilk-bakim.png")
        click("Kişisel günlüğe bağlan")
        shows("yeni aile daveti isteyin")
        click("Adresi kendim yazacağım")
        click("Adresi ve kodu nereden bulurum?")
        shows("1. Bilgisayarda günlüğü")
        capture("ilk-baglan.png")
        click("Vazgeç")
        click("Canlı şekere git")
        shows("Sensör bağlı değil")
    }

    @Test fun `Sibionics seçilince köprü yolu ve alarm uyarısı yazar`() {
        start()
        click("Kuruluma başla")
        click("Devam")
        click("Cihaz")
        click("Sibionics GS1, GS3")
        shows("doğrudan bağlanılamaz")
        shows("düşük şeker alarmını Juggluco'da kurun")
        shows("Nightscout ile bağlan")
        click("Health Connect ile bağlan")
        shows("gerçek verilerle henüz denenmedi")
    }

    @Test fun `rehberden sensör bağlanır, günlük geçilir`() {
        start()
        click("Kuruluma başla")
        shows("Adım 1 / 5")
        shows("Görünümü seçin")
        capture("rehber-tasarim.png")
        click("Devam")
        shows("Adım 2 / 5")
        capture("rehber-2.png")
        click("Sensörü bağla")
        click("Dexcom")
        compose.onNodeWithContentDescription("E-posta veya kullanıcı adı").performTextReplacement("ornek")
        compose.onNodeWithContentDescription("Dexcom şifresi").performTextReplacement("dogru")
        click("Bağlan")
        // Form kapanınca rehber kaldığı adımdan sürer.
        shows("Adım 2 / 5")
        shows("Çalışıyor. Son ölçüm")
        click("Devam")
        shows("Uygulama pompaya komut göndermez.")
        capture("rehber-3.png")
        click("Cihaz")
        click("Omnipod 5")
        shows("Omnipod 5'te en az 30 dakika geç")
        capture("rehber-3-omnipod.png")
        // Kalem seçimi saklanır ve eksik görünmez.
        click("Cihaz")
        click("İnsülin kalemi")
        shows("Elle giriş. Dozlarınızı günlükte")
        click("Devam")
        click("Geri")
        shows("Elle giriş. Dozlarınızı günlükte")
        assertEquals("pen", Setup.pumpDevice(context))
        // Pompa sensörden ayrı bağlanır; form kapanınca rehbere dönülür.
        click("Glooko ile bağlan")
        shows("Pompayı veya sensörü kullanan kişinin Glooko hesabını girin.")
        click("Vazgeç")
        shows("Adım 3 / 5")
        click("Devam")
        shows("Şeker uyarıları")
        capture("rehber-4.png")
        click("Geri")
        shows("Adım 3 / 5")
        click("Devam")
        click("Devam")
        capture("rehber-5.png")
        click("Günlüksüz devam et")
        shows("Kurulum tamam")
        shows("Elle giriş. Dozlarınızı günlükte")
        shows("Kapalı. Şeker düşünce bildirim gelmez.")
        hides("Dozlar kendiliğinden gelmez")
        capture("rehber-6.png")
        click("Uygulamayı aç")
        shows("123")
        // Bilerek geçilen günlük eksik diye hatırlatılmaz; Cihazlarım'dan geri açılır.
        hides("Kurulumda eksik var")
        click("Ayarlar")
        click("Cihazlarım")
        shows("Sensör: Dexcom")
        capture("cihazlarim.png")
        click("Bağlanmadığını Canlı ekranında hatırlat")
        click("Kapat")
        shows("Kurulumda eksik var")
        capture("canli-eksik.png")
    }
}
