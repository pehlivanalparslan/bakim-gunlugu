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

private val HISTORY = Duration.ofDays(90)

/**
 * Pompa ve Loop kayıtlarını kişisel günlüğe aktarır. Önce son 24 saat gönderilir, sonra son aktarımdan beri açık kalan
 * günler (ilk seferde üç ay) gün gün tamamlanır. Yarıda kalırsa kaldığı günden sürer.
 */
class InsulinExport(private val live: LiveViewModel, private val diary: DayViewModel) {
    var problem by mutableStateOf<String?>(null)
        private set

    suspend fun run() {
        problem = null
        val source = live.source as? InsulinSource ?: return
        val name = live.login?.vendor?.title ?: return
        val latest = live.insulin ?: return
        val whom = diary.who
        try {
            val events = latest.forDiary(name)
            if (events == null) {
                problem = tr("İnsülin kaydedilemiyor: {0} bazı kayıtları eksik gönderdi.", name)
                return
            }
            diary.requestFor(whom) { it.savePumpEvents(events) }
            var from = maxOf(live.insulinSentTo ?: latest.to.minus(HISTORY), latest.to.minus(HISTORY))
            while (from < latest.from) {
                val to = minOf(from.plus(Duration.ofDays(1)), latest.from)
                // Eksik okunan eski gün atlanır; bir bozuk kayıt sonraki günleri engellemesin.
                withContext(live.io) { source.insulin(from, to) }.forDiary(name)?.let { day -> diary.requestFor(whom) { it.savePumpEvents(day) } }
                live.markInsulinSent(to)
                from = to
            }
            live.markInsulinSent(latest.to)
            diary.received()
        } catch (e: DiaryException) {
            problem = if (e.problem == DiaryProblem.OTHER) tr("İnsülin: {0}", e.message) else null
        } catch (e: SourceException) {
            problem = tr("Eski insülin kayıtları {0} kaynağından alınamadı; yeniden denenecek.", name)
        }
    }
}
