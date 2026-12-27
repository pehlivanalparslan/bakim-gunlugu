package org.bakimgunlugu.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.Duration
import kotlinx.coroutines.withContext
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryProblem
import org.bakimgunlugu.core.InsulinSource
import org.bakimgunlugu.core.SourceException
import org.bakimgunlugu.core.forDiary
import org.bakimgunlugu.core.tr

private val HISTORY = Duration.ofDays(89)

/**
 * Pompa ve Loop kayıtlarını kişisel günlüğe aktarır. Önce son 24 saat gönderilir, sonra son aktarımdan beri açık kalan
 * günler (ilk seferde üç ay) gün gün tamamlanır. Yarıda kalırsa kaldığı günden sürer. Kaynağın henüz ulaşmadığı gün
 * gönderilmiş sayılmaz.
 */
class InsulinExport(private val live: ConnectionViewModel, private val diary: DayViewModel) {
    var problem by mutableStateOf<String?>(null)
        private set

    suspend fun run() {
        problem = null
        val source = live.source as? InsulinSource ?: return
        val name = live.login?.vendor?.title ?: return
        val latest = live.insulin ?: return
        val whom = diary.who
        try {
            if (latest.incomplete) {
                problem = tr("İnsülin kaydedilemiyor: {0} bazı kayıtları eksik gönderdi.", name)
                return
            }
            latest.forDiary(name)?.let { events -> diary.requestFor(whom) { it.savePumpEvents(events) } }
            val oldest = latest.from.minus(HISTORY)
            var from = maxOf(live.insulinSentTo ?: oldest, oldest)
            while (from < latest.from) {
                val to = minOf(from.plus(Duration.ofDays(1)), latest.from)
                // Eksik okunan eski gün atlanır; bir bozuk kayıt sonraki günleri engellemesin.
                val log = withContext(live.io) { source.insulin(from, to) }
                log.forDiary(name)?.let { day -> diary.requestFor(whom) { it.savePumpEvents(day) } }
                if (log.to > from) live.markInsulinSent(minOf(to, log.to))
                if (log.to < to) return diary.received()
                from = to
            }
            if (latest.to > latest.from) live.markInsulinSent(latest.to)
            diary.received()
        } catch (e: DiaryException) {
            problem = if (e.problem == DiaryProblem.OTHER) tr("İnsülin: {0}", e.message) else null
        } catch (e: SourceException) {
            problem = tr("Eski insülin kayıtları {0} kaynağından alınamadı; yeniden denenecek.", name)
        }
    }
}
