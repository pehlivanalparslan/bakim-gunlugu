package org.bakimgunlugu.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.bakimgunlugu.core.DailyValue
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryProblem
import org.bakimgunlugu.core.DocumentDraft
import org.bakimgunlugu.core.HealthDocument
import org.bakimgunlugu.core.HealthImport
import org.bakimgunlugu.core.HealthView
import org.bakimgunlugu.core.InvalidEntry
import org.bakimgunlugu.core.Measure
import org.bakimgunlugu.core.MeasureDraft
import org.bakimgunlugu.core.NewFile
import org.bakimgunlugu.core.Series
import org.bakimgunlugu.core.StoredFile
import org.bakimgunlugu.core.importable
import org.bakimgunlugu.core.tr

/** Açılmış belge dosyası; yalnız bellekte durur. */
class OpenedFile(val type: String, val bytes: ByteArray)

/** Tıbbi belgeler ve sağlık verileri. Günlükle aynı bağlantıyı ve oturumu kullanır ([day]). */
class HealthViewModel(val day: DayViewModel, private val io: CoroutineDispatcher = Dispatchers.IO) : ViewModel() {
    private val address get() = day.who
    val write get() = day.may("write")
    private var loaded by mutableStateOf<Pair<String?, HealthView>?>(null)
    /** Başka bağlantıdan (örnek veya kişisel) okunan veri gösterilmez. */
    val view get() = loaded?.takeIf { it.first == address }?.second
    var failure by mutableStateOf<String?>(null)
        private set
    private var job: Job? = null

    /** Formun açıldığı günlük. Bağlantı değişirse form kapanır; kişisel belge başka sunucuya gitmez. */
    private var formAddress by mutableStateOf<String?>(null)
    private var openDocument by mutableStateOf<DocumentDraft?>(null)
    private var openMeasure by mutableStateOf<MeasureDraft?>(null)
    private var openSeries by mutableStateOf<Series?>(null)
    private var openFile by mutableStateOf<OpenedFile?>(null)
    val document get() = openDocument.takeIf { formAddress == address }
    val measure get() = openMeasure.takeIf { formAddress == address }
    val series get() = openSeries.takeIf { formAddress == address }
    val file get() = openFile.takeIf { formAddress == address }
    val formOpen get() = document != null || measure != null || series != null

    var busy by mutableStateOf(false)
        private set
    /** Açık formun veya aktarmanın hatası. */
    var message by mutableStateOf<String?>(null)
        private set
    var notice by mutableStateOf<String?>(null)
        private set
    /** Paylaşılan dosyalar, günlük açılana kadar (örneğin giriş beklenirken) burada durur. */
    private var waiting: (() -> List<NewFile>)? = null

    fun load() {
        if (!day.may("health")) return
        job?.cancel()
        val source = address
        job = viewModelScope.launch {
            try {
                loaded = source to day.request { it.health() }
                failure = null
                openWaiting()
                waitingMeasure?.let { if (!busy && !formOpen) addMeasure(it) }
            } catch (e: DiaryException) {
                if (e.problem == DiaryProblem.OTHER) {
                    failure = e.message
                    waitingMeasure = null
                }
            }
        }
    }

    /** Başka uygulamadan paylaşılan dosyalar yeni belge formunda açılır; kullanıcı kaydetmeden gönderilmez. */
    fun receive(read: () -> List<NewFile>) {
        waiting = read
        if (view != null) openWaiting()
    }

    private fun openWaiting() {
        if (busy) return
        val read = waiting ?: return
        waiting = null
        // Yazılmakta olan belge kaybolmasın; dosya ona eklenir.
        if (document == null) addDocument()
        addFiles(read)
    }

    fun addDocument() = open { openDocument = DocumentDraft.new(it) }
    /** Başka sekmeden istenen ölçüm formu; bölüm henüz okunmadıysa okununca açılır. */
    private var waitingMeasure: String? = null
    fun startMeasure(type: String) {
        if (view != null) return addMeasure(type)
        waitingMeasure = type
        load()
    }
    fun edit(document: HealthDocument) = open { openDocument = DocumentDraft.of(document, it) }
    fun addMeasure(type: String = "weight") = open { openMeasure = MeasureDraft.new(it, type) }
    fun edit(measure: Measure) = open { openMeasure = MeasureDraft.of(measure) }
    fun open(series: Series) = open { openSeries = series }

    private fun open(form: (HealthView) -> Unit) {
        val view = view ?: return
        if (busy) return
        waitingMeasure = null
        message = null
        notice = null
        clear()
        formAddress = address
        form(view)
    }

    fun change(next: DocumentDraft) { if (!busy) { message = null; openDocument = next } }
    fun change(next: MeasureDraft) { if (!busy) { message = null; openMeasure = next } }

    fun close() {
        if (busy) return
        clear()
        load()
    }

    fun closeFile() { openFile = null }

    private fun clear() {
        openDocument = null
        openMeasure = null
        openSeries = null
        openFile = null
        message = null
    }

    /** [read] arka planda çalışır; okunamayan dosyada [InvalidEntry] fırlatır. */
    fun addFiles(read: () -> List<NewFile>) = submit {
        val draft = document ?: return@submit
        openDocument = draft.with(withContext(io) { read() })
    }

    fun save() = submit {
        document?.let { first ->
            val input = first.toInput()
            day.request { it.saveDocument(first.id, input) }
            // Yarıda kalırsa ulaşan dosyalar yeniden gönderilmez, kalanlar aynı kimlikle yinelenir.
            first.added.forEach { file ->
                day.request { it.saveFile(first.id, file.id, file.type, file.bytes) }
                openDocument = checkNotNull(openDocument).uploaded(file)
            }
            done(tr("Belge kaydedildi."))
        }
        measure?.let { form ->
            val kind = checkNotNull(view).measureTypes.first { it.code == form.type }
            val input = form.toInput(kind)
            day.request { it.saveMeasure(form.id, input) }
            done(tr("{0} kaydedildi.", input.name ?: kind.name))
        }
    }

    fun delete() = submit {
        document?.let { form ->
            day.request { it.deleteDocument(form.id) }
            done(tr("Belge ve dosyaları silindi."))
        }
        measure?.let { form ->
            day.request { it.deleteMeasure(form.id) }
            done(tr("Kayıt silindi."))
        }
    }

    fun open(stored: StoredFile) = submit {
        val id = checkNotNull(document).id
        openFile = OpenedFile(stored.type, day.request { it.file(id, stored.id) })
    }

    fun delete(stored: StoredFile) = submit {
        val draft = checkNotNull(document)
        day.request { it.deleteFile(draft.id, stored.id) }
        openDocument = draft.copy(stored = draft.stored - stored)
    }

    /** Telefonun sağlık uygulamasından okur ve günlüğe gönderir. Aynı gün yeniden aktarılınca eskisinin yerine geçer. */
    fun importFrom(source: String, read: suspend () -> List<DailyValue>) = submit {
        notice = null
        val view = view ?: return@submit
        val whom = address
        val found = importable(withContext(io) { read() }, view)
        if (found.isEmpty()) throw InvalidEntry(tr("Son 30 günde aktarılacak veri bulunamadı."))
        day.requestFor(whom) { it.importHealth(HealthImport(source, found)) }
        done(tr("{0}: {1} günlük değer aktarıldı.", source, found.size))
    }

    fun refuse(text: String) { message = text }

    fun deleteImported(source: String) = submit {
        day.request { it.deleteImported(source) }
        done(tr("Aktarılan veriler silindi."))
    }

    private fun done(text: String) {
        clear()
        notice = text
        load()
    }

    private fun submit(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        viewModelScope.launch {
            try {
                block()
            } catch (e: InvalidEntry) {
                message = e.message
            } catch (e: DiaryException) {
                // Oturum kapandıysa giriş ekranı açılır; yazılanlar girişten sonra yine buradadır.
                if (e.problem == DiaryProblem.OTHER) message = e.message
            } finally {
                busy = false
            }
        }
    }
}
