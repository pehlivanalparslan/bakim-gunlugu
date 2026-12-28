package org.bakimgunlugu.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.Instant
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
class GlucoseExport(private val live: LiveViewModel, private val diary: DayViewModel, private val pump: PumpViewModel) {
    val connected get() = diary.personal
    /** Kişisel günlük bağlı değilse veya kişi kayıt ekleyemiyorsa kaydedilecek yer yoktur. */
    val possible get() = diary.personal && diary.may("glucose", "write")
    /** Seçilmediyse günlüğün sahibinde açıktır. Davetli kişi kendi sensörünü bağlamış olabilir; onda kendiliğinden açılmaz. */
    val on get() = writes(live)
    /** Pompa dozlarının seçimi sensörünkinden ayrıdır. */
    val pumpOn get() = writes(pump)
    private val sensorInsulin = InsulinExport(live, diary)
    private val pumpInsulin = InsulinExport(pump, diary)
    /** Pompa ayrıca bağlıysa insülin yalnız oradan yazılır; aynı doz iki kaynaktan gelmesin. */
    private val insulin get() = if (pump.login == null) sensorInsulin else pumpInsulin
    private val insulinOn get() = if (pump.login == null) on else pumpOn

    private fun writes(source: ConnectionViewModel) = possible && if (diary.person == null) source.toDiary ?: diary.owner
        // Bir çocuğun kaydı ötekinin günlüğüne yazılmasın: yalnız seçilmiş günlüğe. Kişinin tek günlüğü varsa ve kendisininse seçim sorulmaz.
        else if (source.toWhom != null) source.toDiary == true && source.toWhom == diary.who
        else source.toDiary != false && diary.owner && diary.account?.diaries?.size == 1

    private var problem by mutableStateOf<String?>(null)
    private var sentAt by mutableStateOf<String?>(null)
    private var source: GlucoseSource? = null
    private var sentFor: String? = null
    private var sent = emptySet<GlucoseReading>()

    val status: String
        get() = when {
            diary.personal && !possible -> tr("Günlüğe ölçüm ekleme izniniz yok.")
            !possible -> tr("Raporlar için gerekir. Önce Günlük sekmesinden kişisel günlüğe bağlanın.")
            !on && diary.person != null -> tr("Kapalı. Yalnız sensör {0} üzerindeyse açın; açınca ölçümler bu günlüğe, yalnız bu günlük açıkken yazılır.", diary.person)
            !on -> tr("Raporlar bu kayıtlardan çıkar. Yalnız ölçümler günlüğün sahibine aitse açın.")
            problem != null -> problem!!
            sentAt != null -> tr("Son kayıt {0}. Uygulama açıkken kaydeder; günde en az iki kez ev ağındayken açın.", sentAt)
            else -> tr("Açık. Yeni ölçüm gelince kaydedilir.")
        }

    /** Pompa kartındaki açıklama; yalnız birden çok günlük varken ve kapalıyken gerekir. */
    val pumpNote get() = diary.person?.takeIf { possible && !pumpOn }?.let { tr("Kapalı. Yalnız pompa {0} için kullanılıyorsa açın; açınca dozlar bu günlüğe, yalnız bu günlük açıkken yazılır.", it) }

    /** Günlük ekranındaki kart: kayıtlar nereden geliyor, neyi elle eklemek gerekiyor. */
    val summary: String
        get() {
            pump.login?.let { return pumpSummary(it.vendor) }
            val login = live.login ?: return tr("Sensör bağlı değil. Bağlarsanız şeker buraya kendiliğinden yazılır. Kayıtları \"+\" ile elle de ekleyebilirsiniz.")
            if (!on) return tr("Otomatik kayıt kapalı. Canlı sekmesinden açabilir veya kayıtları \"+\" ile ekleyebilirsiniz.")
            val glucose = glucoseNote(login.vendor)
            if (!diary.may("insulin")) return glucose
            val doses = if (!live.readsInsulin) tr("Bu kaynaktan insülin gelmez; dozları \"+\" ile ekleyin.")
                else insulin.problem ?: tr("Pompa dozları da otomatik gelir; onları elle yazmayın.")
            return "$glucose $doses"
        }

    private fun glucoseNote(vendor: Vendor) = problem ?: when {
        live.error != null -> tr("{0} okunamıyor. Nedeni Canlı sekmesinde yazar.", vendor.title)
        sentAt != null -> tr("Şeker otomatik kaydediliyor. Son ölçüm {0}.", sentAt)
        else -> tr("Şeker otomatik kaydedilir. Yeni ölçüm bekleniyor.")
    }

    private fun pumpSummary(vendor: Vendor): String {
        val sensor = live.login?.vendor
        val glucose = if (sensor == null) tr("Sensör bağlı değil; şekeri \"+\" ile ekleyin.")
            else if (on) glucoseNote(sensor) else tr("Şeker otomatik kaydedilmiyor; Canlı sekmesinden açabilirsiniz.")
        if (!diary.may("insulin")) return glucose
        val log = pump.insulin
        val doses = when {
            !pumpOn -> tr("Pompa dozları günlüğe kaydedilmiyor; dozları \"+\" ile ekleyin.")
            pump.insulinError != null -> pump.insulinError!!.text(vendor)
            insulin.problem != null -> insulin.problem!!
            log == null || !log.isLate(Instant.now()) -> tr("Pompa dozları da otomatik gelir; onları elle yazmayın.")
            log.to <= log.from -> tr("{0} son 24 saat için insülin kaydı vermedi.", vendor.title)
            else -> tr("Pompa dozları {0} kaynağından geç gelir; elle yazmayın, iki kez sayılabilir. Kayıtlar {1} zamanına kadar geldi.", vendor.title, log.untilText)
        }
        return "$glucose $doses"
    }

    /** İnsülin ayrıca gönderilir; ölçümler kaydedilirken insülin takılabilir. */
    val insulinProblem get() = insulin.problem.takeIf { insulinOn }

    suspend fun runInsulin() {
        if (!insulinOn || !diary.may("insulin") || diary.state is DayState.SignedOut) return
        settle(if (pump.login == null) live else pump)
        insulin.run()
    }

    fun turn(on: Boolean) {
        problem = null
        choose(live, on)
    }

    fun turnPump(on: Boolean) = choose(pump, on)

    /** Başka günlük için açık olan seçim, bu günlükten kapatılmaz. */
    private fun choose(source: ConnectionViewModel, on: Boolean) {
        if (diary.person == null) source.saveToDiary(on) else if (on || source.toWhom == null || source.toWhom == diary.who) source.saveToDiary(on, diary.who)
    }

    /** Sonradan ikinci bir günlüğe katılırsa kayıtlar yine bu günlüğe gider. */
    private fun settle(source: ConnectionViewModel) {
        if (diary.person != null && source.toWhom == null) source.saveToDiary(true, diary.who)
    }

    suspend fun run() {
        val login = live.login ?: return
        val current = live.source ?: return
        val whom = diary.who
        if (current !== source || whom != sentFor) {
            source = current
            sentFor = whom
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
            settle(live)
            new.chunked(GlucoseUpload.MAX).forEach { part -> diary.requestFor(whom) { it.saveGlucose(GlucoseUpload.of(name, part)) } }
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
