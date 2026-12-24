package org.bakimgunlugu.app

import android.app.Application
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.bakimgunlugu.core.Language
import org.bakimgunlugu.core.tr
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "tr-w400dp-h900dp-xhdpi")
class AppLanguageTest {
    @get:Rule val compose = createComposeRule()
    private val app: Application get() = RuntimeEnvironment.getApplication()

    @After fun turkish() = AppLanguage.choose(app, "tr")

    @Test fun `seçilen dil saklanır ve süreç yeniden açılınca geri gelir`() {
        compose.setContent { AppTheme { LanguageSetting() } }
        compose.onNodeWithText("Türkçe").assertIsSelected()
        compose.onNodeWithText("English").performClick()
        assertEquals("Save", tr("Kaydet"))
        Language.use("tr")
        AppLanguage.restore(app)
        assertEquals("Save", tr("Kaydet"))
    }

    /** Telefon Türkçe olsa da Android'in tarih seçicisi gibi pencereler uygulamanın dilinde açılır; saat 24 saatlik kalır. */
    @Test fun `ekranın Android metinleri de seçilen dildedir`() {
        AppLanguage.choose(app, "en")
        val activity = Robolectric.buildActivity(HealthPrivacyActivity::class.java).create().get()
        assertEquals("en-TR", activity.resources.configuration.locales[0].toLanguageTag())
        assertEquals("Emergency card", activity.getString(R.string.emergency_card))
    }
}
