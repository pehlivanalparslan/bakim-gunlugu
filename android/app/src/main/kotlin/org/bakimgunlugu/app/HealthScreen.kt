package org.bakimgunlugu.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.health.connect.client.PermissionController
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.bakimgunlugu.core.DocumentDraft
import org.bakimgunlugu.core.HealthView
import org.bakimgunlugu.core.MAX_FILES
import org.bakimgunlugu.core.MeasureDraft
import org.bakimgunlugu.core.NewFile
import org.bakimgunlugu.core.PDF
import org.bakimgunlugu.core.Series
import org.bakimgunlugu.core.StoredFile
import org.bakimgunlugu.core.amountText
import org.bakimgunlugu.core.formatFieldDate
import org.bakimgunlugu.core.limitsText
import org.bakimgunlugu.core.measureGroups
import org.bakimgunlugu.core.noticeOptions
import org.bakimgunlugu.core.rangeText
import org.bakimgunlugu.core.seriesText
import org.bakimgunlugu.core.tr
import org.bakimgunlugu.core.validityText

private val SAMPLE_WARNING get() = tr("Örnek kip: giriş koruması yok. Gerçek belge veya sağlık verisi eklemeyin.")

/** Bakım'daki "Tıbbi belgeler" ve "Sağlık verileri" bölümleri. */
@Composable
internal fun HealthSections(model: HealthViewModel) {
    val view = model.view
    val context = LocalContext.current
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { clearOpenedDocuments(context) } }

    Section(tr("Tıbbi belgeler"), tr("Belge ekle").takeIf { model.write }, model::addDocument) {
        model.failure?.let {
            Problem(it)
            SecondButton(tr("Yeniden dene"), onClick = model::load)
        }
        if (view == null) { if (model.failure == null) Small(tr("Yükleniyor…")); return@Section }
        if (view.documents.isEmpty()) Small(tr("ÇÖZGER raporu, ilaç ve sensör raporu, tahlil sonucu gibi belgelerin fotoğrafını veya PDF'ini ekleyin. Süresi dolmadan önce uyarı çıkar."))
        Lines(view.documents.map { d ->
            val about = listOfNotNull(d.institution, d.issued?.let(::formatFieldDate), if (d.files.isEmpty()) tr("Dosya yok") else tr("{0} dosya", d.files.size)).joinToString("\n")
            Line(d.title, about, d.validUntil?.let(::formatFieldDate), validityText(d), d.status == "expired" || d.status == "soon", if (d.editable == true || !model.write) ({ model.edit(d) }) else null)
        })
        if (model.write) Small(tr("Başka uygulamadaki belgeyi “Paylaş” ile Bakım Günlüğü'ne göndererek de ekleyebilirsiniz."))
    }

    Section(tr("Sağlık verileri"), tr("Değer ekle").takeIf { model.write }, { model.addMeasure() }) {
        if (view == null) return@Section
        if (view.series.isEmpty()) Small(tr("Boy, kilo, tansiyon ve tahlil değerlerini ekleyin."))
        measureGroups.forEach { (group, title) ->
            val list = view.series.filter { it.group == group }
            if (list.isNotEmpty()) {
                Text(title, style = Type.bodyStrong)
                Lines(list.map { s ->
                    Line(s.name, seriesText(s), amountText(s.values[0], s.unit), rangeText[s.range], s.range == "below" || s.range == "above") { model.open(s) }
                })
            }
        }
        if (view.series.any { it.range != null }) Small(tr("Aralık, sizin tahlil raporundan yazdığınız aralıktır; değerin ne anlama geldiğini söylemez."))
        if (model.day.personal && model.write) PhoneData(model, view)
    }
}

@Composable
private fun PhoneData(model: HealthViewModel, view: HealthView) {
    val context = LocalContext.current.applicationContext
    var removing by remember { mutableStateOf<String?>(null) }
    if (HealthConnect.available(context)) {
        val permission = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
            if (granted.any { it in HealthConnect.permissions }) model.importFrom(HealthConnect.NAME) { HealthConnect.read(context) }
            else model.refuse(tr("{0} izni verilmedi. İzni Health Connect'in uygulama izinlerinden açabilirsiniz.", HealthConnect.NAME))
        }
        // Bütün izinler verilmişse izin ekranı açılmadan sonuç döner.
        SecondButton(if (model.busy) tr("Aktarılıyor…") else tr("{0}'ten aktar", HealthConnect.NAME), !model.busy) { permission.launch(HealthConnect.permissions) }
        Small(tr("Son 30 günün kilo, boy, tansiyon, dinlenme nabzı, adım, hareket ve uyku verisini alır. Şeker, insülin ve karbonhidrat iki kez sayılmasın diye alınmaz."))
    } else if (HealthConnect.needsInstall(context)) {
        Small(tr("Adım, uyku ve kilo gibi verileri aktarmak için Play Store'dan Health Connect uygulamasını yükleyin veya güncelleyin."))
    }
    Problem(model.message)
    view.sources.forEach { SecondButton(tr("{0}: aktarılanları sil", it), !model.busy) { removing = it } }
    removing?.let { source ->
        Confirm(tr("Aktarılan veriler silinsin mi?"), tr("{0} kaynağından aktarılan bütün değerler günlükten kalıcı olarak silinir. Telefondaki kayıtlar kalır.", source), { removing = null }) { model.deleteImported(source) }
    }
}

@Composable
internal fun HealthPage(model: HealthViewModel, modifier: Modifier) {
    val view = model.view ?: return
    val file = model.file
    val document = model.document
    val measure = model.measure
    val series = model.series
    when {
        file != null -> FileViewer(file, modifier, model::closeFile)
        document != null && !model.write -> DocumentDetails(model, view, document, modifier)
        document != null -> DocumentForm(model, view, document, modifier)
        measure != null -> MeasureForm(model, view, measure, modifier)
        series != null -> History(model, view, series, modifier)
    }
}

/** Kayıt ekleme izni olmayan kişi belgeyi yalnız okur. */
@Composable
private fun DocumentDetails(model: HealthViewModel, view: HealthView, draft: DocumentDraft, modifier: Modifier) {
    BackHandler(onBack = model::close)
    FormPage(modifier, tr("Belge"), !model.busy, model::close, actions = { Problem(model.message) }) {
        Text(draft.title.ifEmpty { view.documentTypes.firstOrNull { it.code == draft.type }?.name.orEmpty() }, style = Type.section)
        draft.stored.forEachIndexed { index, file -> OpenButton(model, index, file) }
        listOf(tr("Belge tarihi") to draft.issued?.let(::formatFieldDate), tr("Geçerlilik bitişi") to draft.validUntil?.let(::formatFieldDate), tr("Kurum") to draft.institution, tr("Not") to draft.notes)
            .forEach { (label, value) -> if (!value.isNullOrEmpty()) Text("$label: $value") }
    }
}

@Composable
private fun OpenButton(model: HealthViewModel, index: Int, file: StoredFile) =
    SecondButton(tr("{0}. dosyayı aç ({1})", index + 1, if (file.type == PDF) "PDF" else tr("fotoğraf")), !model.busy) { model.open(file) }

@Composable
private fun DocumentForm(model: HealthViewModel, view: HealthView, draft: DocumentDraft, modifier: Modifier) {
    val context = LocalContext.current
    val enabled = !model.busy
    val kind = view.documentTypes.first { it.code == draft.type }
    var asking by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<StoredFile?>(null) }
    BackHandler(onBack = model::close)
    FormPage(modifier, if (draft.editing) tr("Belge") else tr("Belge ekle"), enabled, model::close, actions = {
        Problem(model.message)
        MainButton(if (model.busy) tr("Lütfen bekleyin…") else tr("Kaydet"), enabled, model::save)
    }) {
        if (!model.day.personal) Notice { NoticeText(SAMPLE_WARNING) }
        Options(tr("Belge türü"), kind.name, view.documentTypes.map { it.code to it.name }, enabled) { model.change(draft.copy(type = it)) }
        kind.hint?.let { Small(it) }
        draft.stored.forEachIndexed { index, file ->
            Row(Modifier.fillMaxWidth(), gap, Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { OpenButton(model, index, file) }
                SquareButton(Icons.close, tr("{0}. dosyayı sil", index + 1), enabled) { removing = file }
            }
        }
        draft.added.forEach { file ->
            Row(Modifier.fillMaxWidth(), gap, Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(file.name, style = Type.bodyStrong)
                    Small(tr("Kaydedince gönderilir"))
                }
                SquareButton(Icons.close, tr("{0}: çıkar", file.name), enabled) { model.change(draft.copy(added = draft.added - file)) }
            }
        }
        FileButtons(model, enabled)
        Field(tr("Adı, farklıysa"), draft.title, enabled, KeyboardType.Text, KeyboardCapitalization.Sentences, kind.name) { model.change(draft.copy(title = it.take(100))) }
        DateField(tr("Belge tarihi"), draft.issued, view.today, enabled, context) { model.change(draft.copy(issued = it)) }
        DateField(tr("Geçerlilik bitişi"), draft.validUntil, view.today, enabled, context) { model.change(draft.copy(validUntil = it)) }
        Small(tr("Süresiz belgede bitişi boş bırakın."))
        val notices = noticeOptions(kind, draft.noticeDays)
        Options(tr("Ne zaman hatırlatılsın?"), (notices.find { it.first == draft.noticeDays } ?: notices.first()).second, notices.map { (days, name) -> days?.toString().orEmpty() to name }, enabled) {
            model.change(draft.copy(noticeDays = it.toIntOrNull()))
        }
        Small(tr("Bildirim, telefon hatırlatmaları açıksa gelir; 30 ve 7 gün kala ve son gün yinelenir."))
        Field(tr("Kurum"), draft.institution, enabled, KeyboardType.Text, KeyboardCapitalization.Words) { model.change(draft.copy(institution = it.take(100))) }
        NoteField(tr("Not"), draft.notes, enabled, 500) { model.change(draft.copy(notes = it)) }
        if (draft.editing) SecondButton(tr("Belgeyi sil"), enabled) { asking = true }
    }
    if (asking) Confirm(tr("Belge silinsin mi?"), tr("Belge ve bütün dosyaları kalıcı olarak silinir ve geri alınamaz."), { asking = false }, model::delete)
    removing?.let { file -> Confirm(tr("Dosya silinsin mi?"), tr("Bu dosya kalıcı olarak silinir ve geri alınamaz."), { removing = null }) { model.delete(file) } }
}

@Composable
private fun DateField(label: String, value: String?, today: String, enabled: Boolean, context: Context, onChange: (String?) -> Unit) =
    Row(Modifier.fillMaxWidth(), gap, Alignment.Bottom) {
        PickField(label, value?.let(::formatFieldDate) ?: tr("Yazılmadı"), enabled, Modifier.weight(1f)) { pickDate(context, value ?: today, onChange) }
        if (value != null) Box(Modifier.padding(bottom = 4.dp)) { SquareButton(Icons.close, tr("{0}: boşalt", label), enabled) { onChange(null) } }
    }

@Composable
private fun FileButtons(model: HealthViewModel, enabled: Boolean) {
    val context = LocalContext.current.applicationContext
    var missing by remember { mutableStateOf<String?>(null) }
    fun add(uris: List<Uri>) { if (uris.isNotEmpty()) model.addFiles { uris.map { readDocument(context, it) } } }
    val picture = File(context.cacheDir, "photo/belge.jpg")
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        if (taken) model.addFiles { try { listOf(readDocument(context, Uri.fromFile(picture))).map { NewFile(tr("Fotoğraf"), it.type, it.bytes) } } finally { picture.delete() } }
        else picture.delete()
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_FILES), ::add)
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), ::add)
    fun open(what: String, start: () -> Unit) { missing = try { start(); null } catch (_: ActivityNotFoundException) { tr("Bu telefonda {0} uygulaması bulunamadı.", what) } }
    val shoot = rememberCameraPermission { given ->
        if (!given) missing = CAMERA_REFUSED
        else open("kamera") {
            picture.parentFile!!.mkdirs()
            camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.photo", picture))
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SecondButton(tr("Fotoğraf çek"), enabled, shoot)
        SecondButton(tr("Galeriden seç"), enabled) { open("galeri") { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) } }
        SecondButton(tr("PDF veya dosya seç"), enabled) { open("dosya") { files.launch(arrayOf(PDF, "image/*")) } }
        Problem(missing)
    }
}

@Composable
private fun MeasureForm(model: HealthViewModel, view: HealthView, draft: MeasureDraft, modifier: Modifier) {
    val context = LocalContext.current
    val enabled = !model.busy
    val kind = view.measureTypes.first { it.code == draft.type }
    var asking by remember { mutableStateOf(false) }
    BackHandler(onBack = model::close)
    FormPage(modifier, if (draft.editing) tr("Değeri düzelt") else tr("Değer ekle"), enabled, model::close, actions = {
        Problem(model.message)
        MainButton(if (model.busy) tr("Gönderiliyor…") else tr("Kaydet"), enabled, model::save)
    }) {
        if (!model.day.personal) Notice { NoticeText(SAMPLE_WARNING) }
        Options(tr("Ne ölçüldü?"), kind.name, view.measureTypes.map { it.code to it.name }, enabled) { model.change(draft.copy(type = it)) }
        if (kind.group == "lab") Small(tr("HbA1c sonucunu “Düzenli kontroller” bölümünden ekleyin.") + if (draft.other) "" else tr(" Raporunuzdaki birim farklıysa “Diğer tahlil” seçin."))
        if (draft.other) {
            Field(tr("Tahlilin adı"), draft.name, enabled, KeyboardType.Text, KeyboardCapitalization.Sentences) { model.change(draft.copy(name = it.take(100))) }
            Field(tr("Birimi"), draft.unit, enabled, KeyboardType.Text) { model.change(draft.copy(unit = it.take(20))) }
        }
        Field(if (draft.pressure) tr("Büyük tansiyon (mmHg)") else if (kind.unit.isEmpty()) tr("Değer") else tr("Değer ({0})", kind.unit), draft.value, enabled, KeyboardType.Decimal) { model.change(draft.copy(value = it)) }
        if (draft.pressure) Field(tr("Küçük tansiyon (mmHg)"), draft.value2, enabled, KeyboardType.Number) { model.change(draft.copy(value2 = it)) }
        if (kind.group == "lab") {
            Row(horizontalArrangement = gap) {
                Box(Modifier.weight(1f)) { Field(tr("Aralığın altı"), draft.low, enabled, KeyboardType.Decimal) { model.change(draft.copy(low = it)) } }
                Box(Modifier.weight(1f)) { Field(tr("Aralığın üstü"), draft.high, enabled, KeyboardType.Decimal) { model.change(draft.copy(high = it)) } }
            }
            Small(tr("Referans aralığı laboratuvara ve yaşa göre değişir; raporunuzda yazanı girin veya boş bırakın."))
        }
        PickField(tr("Tarih"), formatFieldDate(draft.day), enabled, Modifier.fillMaxWidth()) { pickDate(context, draft.day) { model.change(draft.copy(day = it)) } }
        if (draft.editing) SecondButton(tr("Kaydı sil"), enabled) { asking = true }
    }
    if (asking) Confirm(tr("Kayıt silinsin mi?"), tr("Bu kayıt kalıcı olarak silinir ve geri alınamaz."), { asking = false }, model::delete)
}

@Composable
private fun History(model: HealthViewModel, view: HealthView, series: Series, modifier: Modifier) {
    BackHandler(onBack = model::close)
    FormPage(modifier, series.name, true, model::close, actions = {
        if (model.write && view.measureTypes.any { it.code == series.type }) MainButton(tr("Yeni değer ekle")) { model.addMeasure(series.type) }
    }) {
        Lines(series.values.map { m ->
            Line(formatFieldDate(m.day), listOfNotNull(m.source, limitsText(m)).joinToString("\n").ifEmpty { null }, amountText(m, series.unit), onClick = if (model.write && m.editable == true) ({ model.edit(m) }) else null)
        })
    }
}

/** PDF sayfaları veya fotoğraf. Dosya yalnız bellekten gösterilir. */
@Composable
private fun FileViewer(file: OpenedFile, modifier: Modifier, onClose: () -> Unit) {
    val context = LocalContext.current
    var zoom by remember { mutableStateOf(1) }
    var problem by remember { mutableStateOf<String?>(null) }
    val pages = remember(file) { runCatching { Pages(context, file) }.getOrNull() }
    DisposableEffect(pages) { onDispose { pages?.close() } }
    BackHandler(onBack = onClose)
    Column(modifier) {
        TopBar(tr("Belge"), onClose = onClose)
        Row(Modifier.padding(horizontal = 12.dp).fillMaxWidth(), gap) {
            Box(Modifier.weight(1f)) { SecondButton(if (zoom == 1) tr("Büyüt") else tr("Sığdır")) { zoom = if (zoom == 1) 2 else 1 } }
            Box(Modifier.weight(1f)) {
                SecondButton(tr("Başka uygulamada aç")) {
                    problem = try { openElsewhere(context, file); null } catch (_: ActivityNotFoundException) { tr("Bu dosyayı açan bir uygulama yok.") } catch (_: IOException) { tr("Dosya açılamadı.") }
                }
            }
        }
        Problem(problem ?: if (pages == null) tr("Dosya burada gösterilemiyor. Başka uygulamada açmayı deneyin.") else null, Modifier.padding(12.dp))
        if (pages != null) BoxWithConstraints(Modifier.fillMaxSize().padding(top = 12.dp)) {
            val width = maxWidth * zoom
            val pixels = with(LocalDensity.current) { width.roundToPx() }
            LazyColumn(Modifier.fillMaxSize().horizontalScroll(rememberScrollState()), verticalArrangement = gap) {
                items(pages.count) { index ->
                    val picture by produceState<ImageBitmap?>(null, pages, index, pixels) {
                        value = withContext(Dispatchers.IO) { runCatching { pages.draw(index, pixels)?.asImageBitmap() }.getOrNull() }
                    }
                    Box(Modifier.width(width).heightIn(min = 120.dp)) {
                        picture?.let { Image(it, tr("Sayfa {0} / {1}", index + 1, pages.count), Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Options(label: String, selected: String, options: List<Pair<String, String>>, enabled: Boolean, onSelect: (String) -> Unit) = Box {
    var open by remember { mutableStateOf(false) }
    PickField(label, selected, enabled, Modifier.fillMaxWidth()) { open = true }
    DropdownMenu(open, { open = false }) {
        options.forEach { (code, name) -> DropdownMenuItem({ Text(name) }, onClick = { open = false; onSelect(code) }) }
    }
}

@Composable
internal fun Confirm(title: String, text: String, onClose: () -> Unit, onYes: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text(title) },
    text = { Text(text) },
    confirmButton = { TextButton(onClick = { onClose(); onYes() }) { Text(tr("Evet, sil")) } },
    dismissButton = { TextButton(onClick = onClose) { Text(tr("Hayır, kalsın")) } },
)
