package org.bakimgunlugu.app

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import org.bakimgunlugu.core.tr

private fun sizeName(percent: Int) = when (percent) {
    100 -> tr("Normal")
    125 -> tr("Büyük")
    150 -> tr("Daha büyük")
    else -> tr("En büyük")
}

/** Bu telefona özgü ayarlar; giriş yapmadan da açılır. */
@Composable
internal fun SettingsPanel(openDevices: () -> Unit, openGuide: () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val now = Ease.now
    LaunchedEffect(Unit) { Talk.prepare(context) }
    LinkCard(tr("Cihazlarım"), tr("Sensör, pompa ve günlük: durumu ve bağlantısı"), openDevices)
    LinkCard(tr("Kurulum rehberi"), tr("İlk açılıştaki adımları yeniden gösterir"), openGuide)
    DesignSetting()
    LanguageSetting()
    Panel {
        Heading(tr("Erişilebilirlik"), style = Type.section)
        Text(tr("Yazı boyutu"), Modifier.padding(top = 14.dp, bottom = 8.dp), style = Type.label)
        Choice(textSizes, now.text, ::sizeName, perRow = 2) {
            if (it == now.text) return@Choice
            Ease.change(context, now.copy(text = it))
            // Yazı boyutu pencerelere de uygulansın diye ekran yeniden kurulur; yazılanlar korunur.
            activity?.recreate()
        }
        Turn(tr("Yüksek karşıtlık"), tr("Yazı ve çizgiler belirginleşir. Telefonunuzda bu ayar açıksa kendiliğinden uygulanır."), now.contrast) { Ease.change(context, now.copy(contrast = it)) }
        Turn(tr("Büyük düğmeler"), tr("Düğmeler ve alanlar büyür, daha kolay basılır."), now.big) { Ease.change(context, now.copy(big = it)) }
        Turn(
            tr("Yanıtları sesli oku"),
            if (Talk.ready != false) tr("Sesli komutun yanıtı ve anlaşılan kayıt okunur. Yakınınızdakiler değerlerinizi duyabilir.")
            else tr("Bu cihazda uygun ses bulunamadı. Cihazın ayarlarından ses ekleyince çalışır."),
            now.speak,
        ) { Ease.change(context, now.copy(speak = it)) }
    }
    Panel {
        Text(tr("Telefonun kendi ayarları"), style = Type.section)
        Small(tr("Ekran okuyucu (TalkBack), bildirimde yanıp sönen ışık, titreşim ve renk düzeltme telefonun erişilebilirlik ayarlarındadır. Uygulama hepsiyle birlikte kullanılabilir."), Modifier.padding(top = 4.dp, bottom = 12.dp))
        SecondButton(tr("Telefonun erişilebilirlik ayarlarını aç")) {
            try { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (_: ActivityNotFoundException) {}
        }
    }
}

@Composable
private fun Turn(label: String, about: String, on: Boolean, change: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = change).heightIn(min = tall(56)).padding(top = 14.dp),
    gap, Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(label, style = Type.bodyStrong)
        Small(about)
    }
    Switch(on, null)
}
