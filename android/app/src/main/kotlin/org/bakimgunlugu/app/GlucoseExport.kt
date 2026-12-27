package org.bakimgunlugu.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.withContext
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryProblem
import org.bakimgunlugu.core.GlucoseReading
import org.bakimgunlugu.core.GlucoseSource
import org.bakimgunlugu.core.GlucoseUpload
import org.bakimgunlugu.core.SourceException
import org.bakimgunlugu.core.Vendor
import org.bakimgunlugu.core.canBeStored
import org.bakimgunlugu.core.formatClock
import org.bakimgunlugu.core.tr

private const val HISTORY_MINUTES = 90 * 1440

/**
 * Canlı ölçümleri kişisel günlüğe kaydeder; kişi kapatmadıysa ve uygulama açıkken. Bilgisayara ulaşılamazsa bir sonraki
 * ölçümde yeniden dener; kaynak son saatleri yeniden verdiği için kısa kopmalarda ölçüm kaybolmaz.
 */
class GlucoseExport(private val live: LiveViewModel, private val diary: DayViewModel) {
    val connected get() = diary.personal
    /** Kişisel günlük bağlı değilse veya kişi kayıt ekleyemiyorsa kaydedilecek yer yoktur. */
    val possible get() = diary.personal && diary.may("glucose", "write")
    /** Seçilmediyse günlüğün sahibinde açıktır. Davetli kişi kendi sensörünü bağlamış olabilir; onda kendiliğinden açılmaz. */
    val on get() = possible && (live.toDiary ?: diary.owner)
    private val insulin = InsulinExport(live, diary)
    private var problem by mutableStateOf<String?>(null)
    private var sentAt by mutableStateOf<String?>(null)
    private var source: GlucoseSource? = null
    private var sent = emptySet<GlucoseReading>()

    val status: String
        get() = when {
            diary.personal && !possible -> tr("Günlüğe ölçüm ekleme izniniz yok.")
            !possible -> tr("Raporlar için gerekir. Önce Günlük sekmesinden kişisel günlüğe bağlanın.")
            !on -> tr("Raporlar bu kayıtlardan çıkar. Yalnız ölçümler günlüğün sahibine aitse açın.")
            problem != null -> problem!!
            sentAt != null -> tr("Son kayıt {0}. Uygulama açıkken kaydeder; günde en az iki kez ev ağındayken açın.", sentAt)
            else -> tr("Açık. Yeni ölçüm gelince kaydedilir.")
        }

    /** Günlük ekranındaki kart: kayıtlar nereden geliyor, neyi elle eklemek gerekiyor. */
    val summary: String
        get() {
            val login = live.login ?: return tr("Sensör bağlı değil. Bağlarsanız şeker buraya kendiliğinden yazılır. Kayıtları \"+\" ile elle de ekleyebilirsiniz.")
            if (!on) return tr("Otomatik kayıt kapalı. Canlı sekmesinden açabilir veya kayıtları \"+\" ile ekleyebilirsiniz.")
            val glucose = problem ?: when {
                live.error != null -> tr("{0} okunamıyor. Nedeni Canlı sekmesinde yazar.", login.vendor.title)
                sentAt != null -> tr("Şeker otomatik kaydediliyor. Son ölçüm {0}.", sentAt)
                else -> tr("Şeker otomatik kaydedilir. Yeni ölçüm bekleniyor.")
            }
            if (!diary.may("insulin")) return glucose
            val doses = if (!live.readsInsulin) tr("Bu kaynaktan insülin gelmez; dozları \"+\" ile ekleyin.")
                else insulin.problem ?: tr("Pompa dozları da otomatik gelir; onları elle yazmayın.")
            return "$glucose $doses"
        }

    /** İnsülin ayrıca gönderilir; ölçümler kaydedilirken insülin takılabilir. */
    val insulinProblem get() = insulin.problem.takeIf { on }

    suspend fun runInsulin() {
        if (on && diary.may("insulin") && diary.state !is DayState.SignedOut) insulin.run()
    }

    fun turn(on: Boolean) {
        problem = null
        live.saveToDiary(on)
    }

    suspend fun run() {
        val login = live.login ?: return
        val current = live.source ?: return
        if (current !== source) {
            source = current
            sent = emptySet()
            sentAt = null
        }
        if (!on || live.readings.isEmpty()) return
        if (diary.state is DayState.SignedOut) {
            problem = tr("Kaydedilemiyor. Günlük sekmesinden giriş yapın.")
            return
        }
        try {
            // Nightscout eski kayıtları da tutar; ilk açılışta üç aylık rapor hemen dolsun.
            val history = login.vendor == Vendor.NIGHTSCOUT && !live.historySent
            val all = (if (history) withContext(live.io) { current.readings(HISTORY_MINUTES) } else live.readings).filter { it.canBeStored }
            val name = listOfNotNull(login.vendor.title, login.person).joinToString(" · ").take(50)
            val new = all.filter { it !in sent }
            new.chunked(GlucoseUpload.MAX).forEach { part -> diary.request { it.saveGlucose(GlucoseUpload.of(name, part)) } }
            sent = all.toSet()
            if (new.isNotEmpty()) diary.received()
            if (history) live.markHistorySent()
            problem = null
            sentAt = all.lastOrNull()?.let { formatClock(it.time) }
        } catch (e: DiaryException) {
            problem = if (e.problem == DiaryProblem.OTHER) e.message else tr("Kaydedilemiyor. Günlük sekmesinden giriş yapın.")
        } catch (e: SourceException) {
            problem = tr("Eski ölçümler {0} kaynağından alınamadı; yeniden denenecek.", login.vendor.title)
        }
    }
}
