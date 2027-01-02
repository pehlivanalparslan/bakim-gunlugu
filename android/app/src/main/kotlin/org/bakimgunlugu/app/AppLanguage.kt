package org.bakimgunlugu.app

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import java.util.Locale
import org.bakimgunlugu.core.HealthRecords
import org.bakimgunlugu.core.Language
import org.bakimgunlugu.core.tr

/** Dil, süreç nasıl açılırsa açılsın ilk iş yüklenir: bildirim, bileşen ve hatırlatmalar ekran açılmadan da yazılır. */
open class BakimApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppLanguage.restore(this)
        HealthRecords.phone = PhoneHealthRecords(this)
        AppDesign.restore(this)
    }
}

/** Kişinin seçtiği dil. Seçilmediyse Türkçedir; telefonun dili değiştirmez. */
object AppLanguage {
    var code by mutableStateOf(Language.code)
        private set

    private fun saved(context: Context) = context.getSharedPreferences("language", Context.MODE_PRIVATE)

    fun restore(context: Context) = use(saved(context).getString("code", null).orEmpty())

    /** Bildirim ve bileşen hemen yeni dilde yazılır; ekranı çağıran yeniler. */
    fun choose(context: Context, next: String) {
        saved(context).edit { putString("code", next) }
        use(next)
        LiveUpdates.sync(context)
    }

    private fun use(next: String) {
        Language.use(next)
        code = Language.code
    }

    /** Kişinin yazı boyutu seçimi de buradan geçer; etkinliğin yapılandırması yalnız bir kez değiştirilebilir.
     * Tarih seçici gibi Android'in kendi pencereleri de seçilen dilde olsun. Türkiye bölgesi 24 saati ve pazartesiyi korur. */
    fun configuration(base: Context) = (Ease.configuration(base) ?: Configuration().apply { fontScale = 0f }).apply {
        setLocale(Locale.Builder().setLanguage(Language.code).setRegion("TR").build())
    }
}

/** Dil seçimi. Dillerin adı çevrilmez; kişi kendi dilini her durumda tanır. */
@Composable
internal fun LanguageSetting() {
    val context = LocalContext.current.applicationContext
    val activity = LocalActivity.current
    Panel {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Heading(if (AppLanguage.code == "en") tr("Dil") else "${tr("Dil")} · Language", style = Type.section)
            Choice(Language.choices, Language.choices.first { it.code == AppLanguage.code }, { it.name }) {
                if (it.code != AppLanguage.code) {
                    AppLanguage.choose(context, it.code)
                    activity?.recreate()
                }
            }
            if (AppLanguage.code != Language.choices.first().code) Small(tr("Çeviriyi bir sağlık uzmanı kontrol etmedi. Emin olmadığınız yerde Türkçesine bakın."))
        }
    }
}
