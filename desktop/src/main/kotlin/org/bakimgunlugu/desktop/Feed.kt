package org.bakimgunlugu.desktop

import java.time.Duration
import java.time.Instant
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryProblem
import org.bakimgunlugu.core.Glance
import org.bakimgunlugu.core.GlucoseReading
import org.bakimgunlugu.core.GlucoseSource
import org.bakimgunlugu.core.SavedSource
import org.bakimgunlugu.core.ScreenLogin
import org.bakimgunlugu.core.SourceDraft
import org.bakimgunlugu.core.SourceException
import org.bakimgunlugu.core.SourceLogin
import org.bakimgunlugu.core.Target
import org.bakimgunlugu.core.findPeople
import org.bakimgunlugu.core.inOrder
import org.bakimgunlugu.core.nextPoll
import org.bakimgunlugu.core.tr

/** Ekranda görünen her şey. [hidden]: kişi değeri gizledi; ekranlar [current] dışında değer okumaz. */
data class Shown(
    val glance: Glance, val readings: List<GlucoseReading> = emptyList(), val person: String? = null, val target: Target? = null,
    val problem: String? = null, val hidden: Boolean = false,
) {
    /** Büyük yazılabilecek tek ölçüm: güncel ve gizlenmemiş. */
    val current get() = (glance as? Glance.Current)?.reading.takeIf { !hidden }
    val title get() = if (hidden) tr("Değer gizli") else glance.title
    val detail get() = if (hidden) tr("Menüden \"Değeri gizle\"yi kaldırın") else if (glance == Glance.NeedsApp) tr("Menüden \"Bağlantı\"yı seçin") else glance.detail
    val spoken get() = listOfNotNull(person, if (current != null) glance.spoken else "$title. $detail", problem).joinToString(", ")
}

/** Kaynağı veya günlük ekranını okur. [poll] engelleyicidir ve tek iş parçacığından çağrılır; [shown] her yerden okunur. */
class Feed(
    private val store: Store,
    private val makeSource: (SourceLogin) -> GlucoseSource = { it.makeSource() },
    private val readScreen: (ScreenLogin) -> ScreenLogin.Seen = { it.read() },
    private val clock: () -> Instant = Instant::now,
) {
    @Volatile var saved: Saved = store.load()
        private set
    @Volatile private var readings = emptyList<GlucoseReading>()
    @Volatile private var target: Target? = null
    @Volatile private var problem: String? = null
    /** Uykudan uyanan bilgisayarda süre değil saat karşılaştırılır; geciken okuma hemen yapılır. */
    @Volatile private var nextAt = Instant.MIN
    private var open: Pair<SourceLogin, GlucoseSource>? = null
    private var failures = 0

    val connected get() = saved.source != null || saved.screen != null
    val due get() = connected && saved.source?.rejected == null && clock() >= nextAt

    fun shown(): Shown {
        val now = clock()
        val saved = saved
        val last = readings.lastOrNull() ?: saved.source?.last
        val glance = if (!connected || saved.source?.rejected != null) Glance.NeedsApp else Glance.ofReading(last, now)
        return Shown(glance, if (saved.hidden) emptyList() else readings.filter { it.time > now - HISTORY }, saved.source?.person, target, problem, saved.hidden)
    }

    @Synchronized
    fun change(change: (Saved) -> Saved) {
        val next = change(saved)
        store.save(next)
        val moved = next.source?.login != saved.source?.login || next.screen != saved.screen
        saved = next
        if (moved) {
            readings = emptyList()
            target = null
            problem = null
            failures = 0
            open = null
            nextAt = Instant.MIN
        }
    }

    fun poll() {
        val before = saved
        val result = runCatching {
            before.screen?.let(readScreen) ?: before.source?.let { ScreenLogin.Seen(inOrder(source(it.login).readings(HISTORY.toMinutes().toInt())), null) } ?: return
        }
        synchronized(this) {
            // Bu sırada başka hesaba geçildiyse eskisinin değeri gösterilmez.
            if (saved.screen != before.screen || saved.source?.login != before.source?.login) return
            result.onSuccess { seen ->
                failures = 0
                problem = null
                target = seen.target
                // Kaynak geçici olarak boş dönerse son bilinen ölçüm yaşıyla kalır.
                if (seen.readings.isNotEmpty()) readings = seen.readings
                seen.readings.lastOrNull()?.let { last -> keep { it.received(last, clock()) } }
            }.onFailure { e ->
                failures++
                when (e) {
                    is SourceException -> {
                        problem = e.error.text(before.source!!.login.vendor)
                        // Reddedilen giriş yeniden denenmez; hesap kilitlenmesin.
                        if (e.error.needsSignIn) keep { it.copy(rejected = e.error) }
                    }
                    is DiaryException -> {
                        problem = if (e.problem == DiaryProblem.SIGNED_OUT) tr("Ekran bağlantısı kaldırıldı veya süresi doldu. Yeni kodla yeniden bağlayın.") else e.message
                        if (e.problem == DiaryProblem.SIGNED_OUT) readings = emptyList()
                    }
                    else -> problem = tr("Beklenmeyen bir hata oldu. Yeniden deneniyor.")
                }
            }
            nextAt = clock() + nextPoll(readings.lastOrNull()?.time, clock(), failures)
        }
    }

    /** Kaydedilemezse değer yine gösterilir; yalnız yeniden açılışta bir kez daha okunur. */
    private fun keep(change: (SavedSource) -> SavedSource) {
        val next = saved.copy(source = saved.source?.let(change) ?: return)
        saved = next
        runCatching { store.save(next) }
    }

    private fun source(login: SourceLogin) = open?.takeIf { it.first == login }?.second ?: makeSource(login).also { open = login to it }

    /** Girişi kaynakta dener, kabul edilirse saklar. Hesap birden çok kişiyi izliyorsa [choose] sorar; seçilmezse false. Engelleyicidir. */
    fun connect(draft: SourceDraft, choose: (List<SourceLogin>) -> SourceLogin?): Boolean {
        val login = when (val request = draft.request) {
            is SourceDraft.Request.Login -> request.login
            SourceDraft.Request.InvalidSite -> throw IllegalArgumentException(tr("Site adresi geçerli değil. Adres https:// ile başlamalı."))
            is SourceDraft.Request.People -> findPeople(request).let { it.singleOrNull() ?: choose(it) } ?: return false
        }
        val first = inOrder(makeSource(login).readings(HISTORY.toMinutes().toInt()))
        change { it.copy(source = SavedSource(login, name = draft.chosenName(login)).received(first.lastOrNull(), clock()), screen = null) }
        return true
    }

    fun pair(address: String, serverCode: String, screenCode: String) {
        val screen = ScreenLogin.pair(address, serverCode, screenCode)
        change { it.copy(screen = screen, source = null) }
    }

    /** Girişi bu bilgisayardan siler. Günlük sahibinin listesindeki ekran kaydı da silinir; sunucuya ulaşılamazsa orada kalır. */
    fun disconnect() {
        saved.screen?.let { runCatching { it.leave() } }
        change { it.copy(source = null, screen = null, mini = false) }
    }

    private companion object {
        val HISTORY: Duration = Duration.ofHours(3)
    }
}
