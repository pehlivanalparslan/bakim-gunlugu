package org.bakimgunlugu.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import java.time.Instant
import org.bakimgunlugu.core.GuideStep
import org.bakimgunlugu.core.alertLine
import org.bakimgunlugu.core.tr

/**
 * İlk açılışta ve Ayarlar'dan açılan kurulum rehberi. Her adım geçilebilir; bağlı olanlar bağlı görünür.
 * [firstRun] doğruysa ilk adımda geri tuşu uygulamadan çıkar, değilse rehberi kapatır.
 */
@Composable
internal fun SetupGuide(live: LiveViewModel, pump: PumpViewModel, diary: DayViewModel, firstRun: Boolean, modifier: Modifier, close: () -> Unit) = Followed(live) { now ->
    var step by rememberSaveable { mutableStateOf(GuideStep.WELCOME) }
    val previous = step.previous
    BackHandler(previous != null || !firstRun) { if (previous != null) step = previous else close() }
    Column(modifier) {
        // Yeni adım baştan görünür.
        key(step) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 20.dp), Arrangement.spacedBy(18.dp)) {
                step.number?.let { number ->
                    Row(horizontalArrangement = gap, verticalAlignment = Alignment.CenterVertically) {
                        SquareButton(Icons.back, tr("Geri")) { previous?.let { step = it } }
                        Small(tr("Adım {0} / {1}", number, GuideStep.count))
                    }
                }
                Step(step, live, pump, diary, now)
            }
        }
        HorizontalDivider(color = Tint.line)
        Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
            val context = LocalContext.current
            when {
                step == GuideStep.WELCOME -> {
                    MainButton(tr("Kuruluma başla")) { step = step.next }
                    SecondButton(tr("Kurulumu geç"), onClick = close)
                }
                step == GuideStep.SENSOR && live.login == null -> {
                    MainButton(tr("Sensörü bağla")) { live.openSignIn() }
                    SecondButton(tr("Bu adımı geç")) { step = step.next }
                }
                step == GuideStep.DIARY && !diary.personal -> {
                    MainButton(tr("Kişisel günlüğe bağlan"), onClick = diary::openConnect)
                    SecondButton(tr("Günlüksüz devam et")) {
                        Setup.skipDiary(context, true)
                        step = GuideStep.DONE
                    }
                }
                step == GuideStep.DONE -> MainButton(tr("Uygulamayı aç"), onClick = close)
                else -> MainButton(tr("Devam")) { step = step.next }
            }
        }
    }
}

@Composable
private fun Step(step: GuideStep, live: LiveViewModel, pump: PumpViewModel, diary: DayViewModel, now: Instant) {
    val context = LocalContext.current
    val sensor = live.login?.let { "${tr("Sensör")}: ${it.vendor.title}" } ?: tr("Sensör")
    when (step) {
        GuideStep.WELCOME -> {
            Heading(tr("Bakım Günlüğü'ne hoş geldiniz"))
            Text(tr("Tip 1 diyabette şekeri izlemeyi ve kayıt tutmayı kolaylaştırır. Kurulumda her adımı geçebilir, sonra Ayarlar'dan dönebilirsiniz."))
            Panel {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Feature(Icons.live, tr("Canlı şeker"), tr("Sensörünüzün değeri uygulamada ve kilit ekranında görünür."))
                    Feature(Icons.list, tr("Günlük ve raporlar"), tr("Öğün, insülin ve ölçüm kayıtları; hedef aralıkta geçen süre."))
                    Feature(Icons.care, tr("Bakım"), tr("Set ve sensör değişimi, malzeme, hatırlatmalar ve acil durum kartı."))
                }
            }
            Small(tr("Uygulama sensörünüzün alarmının yerine geçmez ve pompaya komut göndermez."))
        }
        GuideStep.DESIGN -> {
            Heading(tr("Görünümü seçin"))
            Text(tr("Seçtiğiniz görünüm hemen uygulanır; Ayarlar'dan her zaman değiştirebilirsiniz."))
            DesignSetting()
        }
        GuideStep.SENSOR -> {
            Heading(tr("Sensörünüzü bağlayın"))
            Text(tr("Şeker, sensörünüzün markasına ait hesaptan okunur. Markayı seçince hangi hesabın gerektiği yazar; kullanıcı adını ve şifresini hazırlayın. Sensörün kendi uygulamasını silmeyin."))
            Panel { SetupState(sensor, live.sensorState(now)) }
            if (live.login == null) Small(tr("Dexcom kullanıyorsanız önce Dexcom uygulamasında Paylaşım'ı açıp en az bir takipçi ekleyin; yoksa değer gelmez."))
            if (live.login == null) Panel { SensorHelp(live) }
        }
        GuideStep.PUMP -> {
            Heading(pumpTitle)
            Text(tr("Dozlarınızın kayda nasıl geçeceğini seçin."))
            Small(tr("Emin değilseniz bu adımı geçin; dozları elle de yazabilirsiniz."))
            val device = rememberPumpDevice()
            if (doses(live, pump) != null || usesPen(device.value)) Panel { SetupState(pumpTitle, pumpState(live, pump, device.value, now)) }
            Panel { PumpHelp(live, pump, device) }
        }
        GuideStep.PHONE -> {
            Heading(tr("Kilit ekranı ve bildirimler"))
            if (live.login == null) Notice { NoticeText(tr("Sensör bağlı değil. Buradaki seçimler sensörü bağlayınca çalışır.")) }
            LiveUpdatesCards(brief = true)
        }
        GuideStep.DIARY -> {
            Heading(tr("Günlüğünüzü bağlayın"))
            Text(tr("Öğün, insülin ve ölçüm kayıtları, raporlar ve bakım hatırlatmaları günlükte durur. Günlük bu telefonda değil, bir sunucudadır. Bağlanmak için davet bağlantısı veya sunucunun adresi gerekir; ikisi de yoksa sonraki ekran kimden isteyeceğinizi yazar."))
            Panel { SetupState(tr("Günlük"), diary.line) }
            Small(tr("Canlı şeker, kilit ekranı ve şeker uyarısı günlük olmadan da çalışır."))
        }
        GuideStep.DONE -> {
            Heading(if (live.login != null) tr("Kurulum tamam") else tr("Şimdilik bu kadar"))
            Panel {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    SetupState(sensor, live.sensorState(now))
                    SetupState(pumpTitle, pumpState(live, pump, rememberPumpDevice().value, now))
                    SetupState(tr("Şeker uyarısı"), alertLine(Alerts.isOn(context), NotificationManagerCompat.from(context).areNotificationsEnabled(), live.login != null))
                    SetupState(tr("Günlük"), diary.line)
                }
            }
            Text(tr("Eksikleri istediğiniz zaman Ayarlar'daki Cihazlarım'dan tamamlayabilirsiniz."))
        }
    }
}

@Composable
private fun Feature(icon: ImageVector, name: String, about: String) = Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, Arrangement.spacedBy(14.dp)) {
    Icon(icon, null, Modifier.size(24.dp), Tint.accent)
    Column(Modifier.weight(1f)) {
        Text(name, style = Type.bodyStrong)
        Small(about)
    }
}
