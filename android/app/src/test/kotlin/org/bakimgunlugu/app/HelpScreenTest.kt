package org.bakimgunlugu.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.telephony.TelephonyManager
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.foundation.layout.Column
import java.io.File
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryLogin
import org.bakimgunlugu.core.DiaryProblem
import org.bakimgunlugu.core.PlaceKind
import org.bakimgunlugu.core.PlacesView
import org.bakimgunlugu.core.Position
import org.bakimgunlugu.core.SavedSource
import org.bakimgunlugu.core.parsePlaces
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w400dp-h12800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HelpScreenTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    private val app get() = RuntimeEnvironment.getApplication()
    private val asked = mutableListOf<Pair<PlaceKind, Position>>()
    private var answer: (PlaceKind) -> PlacesView = { parsePlaces(File("../../contract/expected/places-${it.code}.json").readText()) }

    private fun panel(country: String? = null, signedIn: Boolean = true, here: Position? = Position.rounded(39.12345, 32.98765)) = compose.setContent {
        AppTheme { Column { HelpPanel(country, if (signedIn) { kind, at -> asked += kind to at; answer(kind) } else null) { here } } }
    }
    private fun allow() = shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
    private fun shows(text: String) = compose.onAllNodesWithText(text, substring = true).onFirst().assertExists()
    private fun hides(text: String) = compose.onAllNodesWithText(text, substring = true).assertCountEquals(0)
    private fun click(text: String) {
        compose.onNode((hasText(text) or hasContentDescription(text)) and hasClickAction()).performClick()
        compose.waitForIdle()
    }
    private fun started(): Intent? = shadowOf(app).nextStartedActivity

    @Test fun `numara izin ve internet olmadan görünür, basınca arama ekranı açılır`() {
        panel(signedIn = false)
        click("Acil çağrı: 112")
        started()!!.let {
            assertEquals(Intent.ACTION_DIAL, it.action)
            assertEquals("tel:112", it.dataString)
        }
        shows("Uygulamanın içinde aramak için giriş yapın")
        hides("En yakın hastane")
        click("Haritada hastane ara")
        assertEquals("https://www.google.com/maps/search/?api=1&query=acil+servis+hastane", started()!!.dataString)
    }

    @Test fun `ülke elle seçilir ve şebeke yoksa sonraki açılışta hatırlanır`() {
        panel()
        click("Bulunduğunuz ülke: Türkiye")
        compose.onNodeWithContentDescription("Ülke ara").performTextInput("alman")
        click("Almanya")
        shows("Numaralar Aralık 2026'da kontrol edildi")
        shows("Seyahat sağlık sigortanızın")
        hides("MHRS")
        assertEquals("DE", app.getSharedPreferences("help", Context.MODE_PRIVATE).getString("country", null))
    }

    @Test fun `şebekenin ülkesi seçili gelir`() {
        shadowOf(app.getSystemService(TelephonyManager::class.java)).setNetworkCountryIso("us")
        panel()
        shows("Acil çağrı: 911")
        shows("Bulunduğunuz ülke: Amerika Birleşik Devletleri")
    }

    @Test fun `seyahat rehberinin verdiği ülke şebekeden önce gelir, numarası bilinmeyen ülkede bu söylenir`() {
        shadowOf(app.getSystemService(TelephonyManager::class.java)).setNetworkCountryIso("tr")
        panel(country = "AQ")
        shows("Acil çağrı: 112")
        shows("Bu ülkenin numarasını doğrulayamadık")
    }

    @Test fun `hastaneler bilinmeyeni söyleyerek listelenir, konum yuvarlanmış gider`() {
        allow()
        panel()
        click("En yakın hastane")
        assertEquals(PlaceKind.HOSPITAL, asked.single().first)
        assertEquals(39.123, asked.single().second.latitude, 0.0)
        shows("Test verisi: yerler uydurmadır")
        shows("Örnek Hastane A")
        shows("Acil servisi olup olmadığı yazmıyor")
        shows("Kaynakta acil servisi yok yazıyor")
        shows("diyabet aciline baktığı bilinmiyor")
        File("build/ekran").apply { mkdirs() }.let { File(it, "acil-yardim.png") }.outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        click("Örnek Hastane A, ara")
        assertEquals("+900000000001", android.net.Uri.decode(started()!!.data!!.schemeSpecificPart))
        click("Örnek Hastane B, yol tarifi")
        assertEquals("https://www.google.com/maps/dir/?api=1&destination=39.02,33.0", started()!!.dataString)
    }

    @Test fun `eczane nöbetçi diye yalnız kaynak söylerse gösterilir`() {
        allow()
        panel()
        click("En yakın eczane")
        shows("açık veya nöbetçi olduğu bilinmiyor")
        val sample = answer(PlaceKind.PHARMACY)
        answer = { sample.copy(duty = "listed", places = sample.places.take(1).map { it.copy(dutyUntil = "2026-12-29T06:00:00Z") }) }
        click("En yakın eczane")
        shows("Şu an nöbetçi olduğu yazan eczaneler")
        shows("Nöbet bitişi:")
        hides("bilinmiyor")
    }

    @Test fun `bulunulan ülke konumdan anlaşılır ve numara değişir`() {
        allow()
        answer = { PlacesView(test = false, country = "US", duty = "off", places = emptyList()) }
        panel()
        click("En yakın hastane")
        shows("Acil çağrı: 911")
        shows("Ülke konumunuza göre seçildi")
        shows("Bu, yakında olmadığı anlamına gelmez")
        shows("OpenStreetMap")
    }

    @Test fun `konum veya servis yoksa numara ve harita kalır`() {
        allow()
        panel(here = null)
        click("En yakın hastane")
        shows("Konum bulunamadı. Haritada arayabilirsiniz.")
        assertEquals(0, asked.size)
        shows("Acil çağrı: 112")
    }

    @Test fun `sunucunun hatası gösterilir`() {
        allow()
        answer = { throw DiaryException(DiaryProblem.OTHER, "Arama servisi yanıt vermedi.") }
        panel()
        click("En yakın eczane")
        shows("Arama servisi yanıt vermedi. Haritada arayabilirsiniz.")
    }

    @Test fun `ana ekrandan açılır`() {
        val diary = DayViewModel(CredentialStore(File(folder.root, "diary"), DiaryLogin.serializer()) { error("kullanılmaz") }, object : FakeDiary() {
            override fun day(day: String) = expected("2026-12-23")
        }, clock = { Instant.parse("2026-12-23T15:30:20Z") }, io = Dispatchers.Unconfined)
        val live = LiveViewModel(CredentialStore(File(folder.root, "source"), SavedSource.serializer()) { error("kullanılmaz") })
        compose.setContent { AppTheme { MainScreen(live, diary) } }
        click("Acil yardım")
        shows("Acil çağrı: 112")
        shows("En yakın hastane")
    }
}
