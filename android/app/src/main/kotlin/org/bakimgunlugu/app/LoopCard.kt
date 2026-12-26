package org.bakimgunlugu.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.time.Duration
import java.time.Instant
import org.bakimgunlugu.core.LoopStatus
import org.bakimgunlugu.core.SourceError
import org.bakimgunlugu.core.Vendor
import org.bakimgunlugu.core.formatAge
import org.bakimgunlugu.core.formatClock
import org.bakimgunlugu.core.formatDays
import org.bakimgunlugu.core.formatNumber
import org.bakimgunlugu.core.tr

/** Loop'un kaynağa yazdığı durum. Yalnız gösterir; pompaya komut veya doz önerisi yoktur. */
@Composable
internal fun LoopCard(model: LiveViewModel, vendor: Vendor, now: Instant) {
    Heading(tr("Loop durumu"), style = Type.section)
    model.loopError?.let {
        Problem(
            if (it == SourceError.BAD_LOGIN) tr("{0} Loop durumunu okuma izni vermedi. Erişim anahtarının yetkisini kontrol edin.", vendor.title)
            else tr("Loop durumu okunamadı. {0}", it.text(vendor)),
        )
    }
    val status = model.loop
    if (status == null) {
        if (model.loopError == null) Small(tr("Yükleniyor…"))
        return
    }
    val lastRun = status.lastRun
    if (status.stopped(now)) StoppedNotice(lastRun?.let { Duration.between(it, now).toMinutes() }, vendor)
    else if (status.failedSince) Notice { NoticeText(tr("Loop'un son denemesi hata verdi. Loop uygulamasına bakın.")) }
    Panel {
        if (lastRun == null && status.failedSince) Fact(tr("Son çalışma"), tr("Son kayıtların hepsi hatalı"))
        else if (lastRun == null) Text(tr("Son 24 saatte Loop kaydı yok. Loop kullanıyorsanız Loop uygulamasını ve {0} bağlantısını kontrol edin.", vendor.title))
        else Fact(tr("Son çalışma"), "${formatAge(Duration.between(lastRun, now).toMinutes().coerceAtLeast(0))} · ${formatClock(lastRun)}")
        if (lastRun != null || status.insulin != null) Fact(tr("Etkisi süren insülin (IOB)"), status.insulin.text(now) { tr("{0} ünite", formatNumber(it)) })
        if (lastRun != null || status.carbs != null) Fact(tr("Emilmekte olan karbonhidrat (COB)"), status.carbs.text(now) { tr("{0} g", formatNumber(it)) })
        HorizontalDivider(Modifier.padding(vertical = 12.dp), color = Tint.line)
        Fact(tr("Sensör yaşı"), status.sensorAt?.let { formatDays(it, now) } ?: tr("Son 30 günde kayıt yok"))
        Fact(tr("Set veya pod yaşı"), status.setAt?.let { formatDays(it, now) } ?: tr("Son 30 günde kayıt yok"))
        Small(tr("Sayılar Loop'un kendi hesabıdır, {0} üzerinden okunur. Buradan pompaya komut gönderilmez ve doz önerilmez.", vendor.title), Modifier.padding(top = 12.dp))
    }
}

/** Eski sayı güncel gibi görünmesin. */
@Composable
private fun LoopStatus.Reported?.text(now: Instant, format: (Double) -> String) = when {
    this == null -> tr("Bilinmiyor")
    isStale(now) -> tr("Güncel değil. {0} değeri: {1}", formatClock(time), format(value))
    else -> format(value)
}

@Composable
private fun Fact(title: String, value: String) = TitleRow(Modifier.padding(vertical = 4.dp).semantics(mergeDescendants = true) {}) {
    Text(title, color = Tint.muted)
    Text(value, style = Type.bodyStrong)
}

@Composable
private fun StoppedNotice(minutes: Long?, vendor: Vendor) = Notice {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        NoticeText(
            if (minutes == null) tr("Loop çalışmayı tamamlayamıyor")
            else if (minutes < 120) tr("{0} dakikadır Loop çalışması görünmüyor", minutes) else tr("{0} saattir Loop çalışması görünmüyor", minutes / 60), strong = true,
        )
        NoticeText(tr("Loop çalışıyor ama telefonunun interneti yok da olabilir; önce Loop uygulamasına bakın."))
        NoticeText(tr("Kontrol edin"), strong = true)
        listOf(
            tr("Loop uygulaması açık mı, bir hata gösteriyor mu?"),
            tr("Loop'un telefonu pompanın yakınında mı, Bluetooth açık mı?"),
            tr("Sensör değeri geliyor mu?"),
            tr("Pompada alarm, boş hazne, bitmiş pil veya durdurma var mı?"),
            tr("Telefonun interneti ve {0} çalışıyor mu?", vendor.title),
        ).forEach { NoticeText("• $it") }
        NoticeText(tr("Düzelene kadar"), strong = true)
        listOf(
            tr("Loop dururken insülin kendiliğinden ayarlanmaz. Pompanın şu an ne verdiğini pompadan veya Loop uygulamasından doğrulayın."),
            tr("Şekeri sensörün kendi uygulamasından izleyin, sensör yoksa parmak ucundan ölçün."),
            tr("Pompa insülin vermiyorsa keton ölçün ve ekibinizin pompa arızası planını uygulayın. Planınız yoksa ekibinizi arayın."),
        ).forEach { NoticeText("• $it") }
    }
}
