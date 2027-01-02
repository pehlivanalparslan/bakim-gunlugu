package org.bakimgunlugu.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.bakimgunlugu.core.GlucoseHistory
import org.bakimgunlugu.core.GlucoseReading
import org.bakimgunlugu.core.GlucoseSource
import org.bakimgunlugu.core.InsulinSource
import org.bakimgunlugu.core.LoopStatus
import org.bakimgunlugu.core.LoopStatusSource
import org.bakimgunlugu.core.SavedSource
import org.bakimgunlugu.core.SourceDraft
import org.bakimgunlugu.core.SourceError
import org.bakimgunlugu.core.SourceException
import org.bakimgunlugu.core.SourceLogin
import org.bakimgunlugu.core.Vendor
import org.bakimgunlugu.core.connectionResult
import org.bakimgunlugu.core.findPeople
import org.bakimgunlugu.core.nextPoll
import org.bakimgunlugu.core.pumpResult

internal const val DAY_MINUTES = 1440

/** Bağlı sensörün verisi. */
class LiveViewModel(
    store: CredentialStore<SavedSource>,
    makeSource: (SourceLogin) -> GlucoseSource = { it.makeSource() },
    askPeople: (SourceDraft.Request.People) -> List<SourceLogin> = { findPeople(it) },
    io: CoroutineDispatcher = Dispatchers.IO,
    onChange: () -> Unit = {},
    private val past: CredentialStore<GlucoseHistory>? = null,
) : ConnectionViewModel(store, makeSource, askPeople, io, onChange) {
    override val forPump get() = false
    var readings by mutableStateOf(emptyList<GlucoseReading>())
        private set
    private var saved by mutableStateOf<GlucoseHistory?>(null)
    /** Yalnız grafik için: [readings] ve telefonda biriken, en çok 48 saatlik daha eski ölçümler. */
    val history get() = saved?.readings?.ifEmpty { null } ?: readings
    private var askedPast = false
    var loaded by mutableStateOf(false)
        private set
    var refreshing by mutableStateOf(false)
        private set
    private var failures = 0
    val readsLoop get() = source is LoopStatusSource
    var loop by mutableStateOf<LoopStatus?>(null)
        private set
    private var loopReadAt: Instant? = null
    var loopError by mutableStateOf<SourceError?>(null)
        private set
    /** Başucunda açık duran siyah ekran. */
    var showNight by mutableStateOf(false)

    init {
        past?.load()?.let { if (it.owner == owner) saved = it else past.delete() }
    }

    private val owner get() = login?.let(GlucoseHistory::owner)

    /** Saklanamazsa grafik bu açılışta yine tamdır. */
    private fun keep(latest: List<GlucoseReading>) {
        val owner = owner ?: return
        val next = (saved ?: GlucoseHistory(owner)).add(latest, Instant.now())
        if (next == saved) return
        saved = next
        runCatching { past?.save(next) }
    }

    /** Nightscout daha eskisini de verir; her bağlantıda bir kez istenir. */
    private suspend fun askPast(source: GlucoseSource) {
        if (askedPast || login?.vendor != Vendor.NIGHTSCOUT) return
        askedPast = true
        try {
            val found = withContext(io) { source.readings(GlucoseHistory.SPAN.toMinutes().toInt()) }
            if (source === this.source) keep(found)
        } catch (_: SourceException) {}
    }

    override fun reset() {
        if (saved?.owner != owner) {
            saved = null
            past?.delete()
        }
        askedPast = false
        readings = emptyList()
        loaded = false
        failures = 0
        loop = null
        loopReadAt = null
        loopError = null
        showNight = false
    }

    override suspend fun firstRead(source: GlucoseSource, vendor: Vendor): First {
        val found = withContext(io) { source.readings(DAY_MINUTES) }
        return First(connectionResult(found, vendor, Instant.now()), found.lastOrNull()) {
            readings = found
            keep(found)
            loaded = true
        }
    }

    /** Elle yenileme: insülin de beklemeden yeniden okunur. */
    fun refreshNow() {
        viewModelScope.launch {
            refresh()
            refreshInsulin()
            refreshLoop()
        }
    }

    private suspend fun refreshLoop() {
        val current = source as? LoopStatusSource ?: return
        if (error?.needsSignIn == true) return
        try {
            val latest = withContext(io) { current.loopStatus(Instant.now()) }
            if (current !== source) return
            loop = latest
            loopReadAt = Instant.now()
            loopError = null
        } catch (e: SourceException) {
            if (current === source) loopError = e.error
        }
    }

    private val loopDue get() = loopError?.needsSignIn != true &&
        loopReadAt.let { it == null || Duration.between(it, Instant.now()) > Duration.ofMinutes(4) }

    private suspend fun refresh() {
        val current = source ?: return
        if (refreshing) return
        refreshing = true
        try {
            val latest = withContext(io) { current.readings(DAY_MINUTES) }
            // Bu sırada çıkış yapıldıysa veya hesap değiştiyse eski hesabın verisi gösterilmez.
            if (current !== source) return
            // Elle yenileme başarılı olduysa giriş yeniden geçerlidir.
            if (error?.needsSignIn == true || latest.lastOrNull() != readings.lastOrNull()) {
                save { it.copy(rejected = null).received(latest.lastOrNull(), Instant.now()) }
            }
            readings = latest
            keep(latest)
            error = null
            loaded = true
            failures = 0
        } catch (e: SourceException) {
            if (current !== source) return
            error = e.error
            failures += 1
            if (e.error.needsSignIn) save { it.copy(rejected = e.error) }
        } finally {
            refreshing = false
        }
    }

    /** Ekran açıkken çalışır; ekran kapanınca iptal edilir. */
    suspend fun poll() {
        while (source != null && error?.needsSignIn != true) {
            refresh()
            if (insulinDue) refreshInsulin()
            if (loopDue) refreshLoop()
            source?.let { if (error == null) askPast(it) }
            delay(nextPoll(readings.lastOrNull()?.time, Instant.now(), failures).toMillis())
        }
    }
}

/**
 * Sensörden ayrı bağlanan pompa. Yalnız insülin okunur; pompaya hiçbir şey gönderilmez. Bağlıyken insülin yalnız buradan
 * gösterilir ve günlüğe yazılır; sensörün kaynağındaki insülin kayıtları kullanılmaz.
 */
class PumpViewModel(
    store: CredentialStore<SavedSource>,
    makeSource: (SourceLogin) -> GlucoseSource = { it.makeSource() },
    io: CoroutineDispatcher = Dispatchers.IO,
) : ConnectionViewModel(store, makeSource, { findPeople(it) }, io, {}) {
    override val forPump get() = true
    /** Ekranda cihazın yanında yazan ad. */
    val title get() = login?.let { name ?: it.vendor.title }

    init {
        insulinError = error
    }

    override fun reset() {}

    override suspend fun firstRead(source: GlucoseSource, vendor: Vendor): First {
        val log = lastDay(source as? InsulinSource ?: throw SourceException(SourceError.SERVICE_CHANGED))
        return First(pumpResult(log, vendor)) { show(log) }
    }

    /** Elle yenileme: reddedilen giriş bir kez daha denenir. */
    fun refreshNow() {
        viewModelScope.launch { refresh() }
    }

    private suspend fun refresh() {
        val rejected = error?.needsSignIn == true
        error = null
        refreshInsulin()
        error = insulinError
        if (rejected || error?.needsSignIn == true) save { it.copy(rejected = error?.takeIf { e -> e.needsSignIn }) }
    }

    /** Ekran açıkken çalışır. Reddedilen giriş kendiliğinden yeniden denenmez; hesap kilitlenmesin. */
    suspend fun poll() {
        while (source != null && error?.needsSignIn != true) {
            refresh()
            delay(300_000)
        }
    }
}
