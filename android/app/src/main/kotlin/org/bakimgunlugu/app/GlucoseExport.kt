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
 * Canlı ölçümleri kişisel günlüğe kaydeder; yalnız kişi açtıysa ve uygulama açıkken. Bilgisayara ulaşılamazsa bir sonraki
 * ölçümde yeniden dener; kaynak son saatleri yeniden verdiği için kısa kopmalarda ölçüm kaybolmaz.
 */
class GlucoseExport(private val live: LiveViewModel, private val diary: DayViewModel) {
    /** Kişisel günlük bağlı değilse veya kişi kayıt ekleyemiyorsa kaydedilecek yer yoktur. */
    val possible get() = diary.personal && diary.may("glucose", "write")
    val on get() = possible && live.toDiary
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
            all.filter { it !in sent }.chunked(GlucoseUpload.MAX).forEach { part -> diary.request { it.saveGlucose(GlucoseUpload.of(name, part)) } }
            sent = all.toSet()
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
