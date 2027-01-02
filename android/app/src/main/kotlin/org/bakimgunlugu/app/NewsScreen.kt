@file:OptIn(ExperimentalLayoutApi::class)

package org.bakimgunlugu.app

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.bakimgunlugu.core.Creator
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryProblem
import org.bakimgunlugu.core.NewsItem
import org.bakimgunlugu.core.NewsView
import org.bakimgunlugu.core.languageName
import org.bakimgunlugu.core.tr

private enum class NewsTab(val kind: String) {
    WORLD("world"), RESEARCH("research"), PEOPLE("post");

    val label get() = when (this) {
        WORLD -> tr("Haberler")
        RESEARCH -> tr("Araştırmalar")
        PEOPLE -> tr("Hesaplar")
    }
}

/** Haberler günlükteki kayıtlardan ayrıdır; dışarıya kayıt gönderilmez. */
class NewsViewModel(val day: DayViewModel) : ViewModel() {
    var opened by mutableStateOf(false)
        private set
    private var loaded by mutableStateOf<Pair<String?, NewsView>?>(null)
    /** Örnek sunucunun uydurma başlıkları kişisel günlükte görünmez. */
    val view get() = loaded?.takeIf { it.first == day.who }?.second
    var failure by mutableStateOf<String?>(null)
        private set
    private var job: Job? = null

    fun open() { opened = true }
    fun leave() { opened = false }

    fun load() {
        job?.cancel()
        val source = day.who
        failure = null
        job = viewModelScope.launch {
            try {
                loaded = source to day.request { it.news() }
            } catch (e: DiaryException) {
                if (e.problem == DiaryProblem.OTHER) failure = e.message
            }
        }
    }
}

/** Bakım sekmesinin sonundaki giriş kartı. */
@Composable
internal fun NewsCard(model: NewsViewModel) = LinkCard(tr("Haberler ve hesaplar"), tr("Tip 1 diyabet haberleri, araştırmalar ve diyabetlilerin hesapları"), model::open)

@Composable
internal fun NewsScreen(model: NewsViewModel, modifier: Modifier) {
    BackHandler(onBack = model::leave)
    LaunchedEffect(model.day.who) { model.load() }
    val view = model.view
    Column(modifier.verticalScroll(rememberScrollState())) {
        TopBar(tr("Haberler ve hesaplar"), onClose = model::leave)
        Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 24.dp), gap) {
            Notice { NoticeText(tr("Haberler ve paylaşımlar tıbbi öneri değildir. Dozunuzu ve tedavinizi bunlara göre değiştirmeyin.")) }
            if (view?.service == "test") Note(tr("Test verisi: başlıklar uydurmadır. Hesap listesi gerçektir."))
            model.failure?.let {
                Notice {
                    NoticeText(tr("Haberler alınamadı."), strong = true)
                    NoticeText(it)
                }
                SecondButton(tr("Yeniden dene"), onClick = model::load)
            }
            if (view != null) Lists(view) else if (model.failure == null) Text(tr("Yükleniyor…"), Modifier.padding(8.dp), color = Tint.muted)
        }
    }
}

@Composable
private fun Lists(view: NewsView) {
    var tab by rememberSaveable { mutableStateOf(NewsTab.WORLD) }
    var lang by rememberSaveable(tab) { mutableStateOf<String?>(null) }
    Choice(NewsTab.entries, tab, { it.label }) { tab = it }
    if (tab == NewsTab.PEOPLE) {
        Note(tr("Kendi tip 1 diyabetini herkese açık anlatan kişiler. Bu uygulamayla bağları yoktur, uygulamayı önermezler. Yazdıkları kendi deneyimleridir."))
        Failed(view, tab)
        view.items("post", null).let { if (it.isNotEmpty()) Panel { Heading(tr("Son paylaşımlar"), style = Type.section); Headlines(it) } }
        Panel {
            Heading(tr("Kişiler"), style = Type.section)
            view.creators.forEachIndexed { index, creator ->
                if (index > 0) HorizontalDivider(color = Tint.line)
                Person(creator)
            }
        }
        Note(tr("Bağlantılar o servisin kendi sitesinde veya uygulamasında açılır; orada o servisin gizlilik kuralları geçerlidir."))
        Note(
            if (view.youtube) tr("Video başlıkları YouTube API Hizmetleri ile alınır.")
            else tr("Son paylaşımlar yalnız blog yazılarını gösterir; videolar ve sosyal medya paylaşımları için hesaba gidin."),
        )
        if (view.youtube) {
            Out(tr("YouTube Hizmet Şartları"), "https://www.youtube.com/t/terms")
            Out(tr("Google Gizlilik Politikası"), "https://policies.google.com/privacy")
        }
        return
    }
    val languages = view.languages(tab.kind)
    if (languages.size > 1) Choice(listOf(null) + languages, lang, { it?.let(::languageName) ?: tr("Bütün diller") }, track = false, perRow = 3) { lang = it }
    Failed(view, tab)
    val shown = view.items(tab.kind, lang)
    Panel {
        if (shown.isNotEmpty()) Headlines(shown) else Small(when {
            view.service == "none" -> tr("Haber alma bu sunucuda kapalı.")
            tab.kind in view.failed -> tr("Gösterilecek başlık yok.")
            tab == NewsTab.WORLD -> tr("Yeni haber bulunamadı.")
            else -> tr("Yeni yayın bulunamadı.")
        })
    }
    if (tab == NewsTab.WORLD) {
        Note(tr("Başlıklar üç haber sitesinden ve dünyadaki siteleri tarayan GDELT Project'ten gelir; tarih, haberin yayımlandığı veya ilk görüldüğü zamandır. Haberlerin doğruluğu denetlenmez, siteye bakıp siz değerlendirin."))
        FlowRow {
            Out("The Conversation", "https://theconversation.com/")
            Out("Medical Xpress", "https://medicalxpress.com/")
            Out("Science Daily", "https://www.sciencedaily.com/")
            Out("GDELT Project", "https://www.gdeltproject.org/")
        }
    } else {
        Note(tr("Kaynak: PubMed, ABD Ulusal Tıp Kütüphanesi. Karşılaştırmalı çalışmalar ve derlemeler; tarih, listeye eklendiği gündür. Tek bir çalışma kesin sonuç sayılmaz."))
        Out("PubMed", "https://pubmed.ncbi.nlm.nih.gov/")
    }
}

@Composable
private fun Note(text: String) = Small(text, Modifier.padding(horizontal = 8.dp))

@Composable
private fun Failed(view: NewsView, tab: NewsTab) {
    if (tab.kind !in view.failed) return
    Notice {
        NoticeText(when (tab) {
            NewsTab.WORLD -> tr("Bazı haber siteleri yanıt vermedi. Liste eksik veya eski olabilir; daha sonra yeniden bakın.")
            NewsTab.RESEARCH -> tr("PubMed yanıt vermedi. Liste eksik veya eski olabilir; daha sonra yeniden bakın.")
            NewsTab.PEOPLE -> tr("Bazı hesaplar yanıt vermedi. Liste eksik veya eski olabilir; daha sonra yeniden bakın.")
        })
    }
}

/** Sayfayı telefonun tarayıcısında veya servisin uygulamasında açar. */
@Composable
internal fun opener(url: String): () -> Unit {
    val browser = LocalUriHandler.current
    val context = LocalContext.current
    return { runCatching { browser.openUri(url) }.onFailure { Toast.makeText(context, tr("Bağlantı açılamadı. Telefonda bir tarayıcı olmalı."), Toast.LENGTH_LONG).show() } }
}

@Composable
private fun Out(label: String, url: String) = TextButton(opener(url)) { Text(label, style = Type.label) }

@Composable
private fun Headlines(items: List<NewsItem>) = Column {
    items.forEachIndexed { index, item ->
        if (index > 0) HorizontalDivider(color = Tint.line)
        Column(
            Modifier.fillMaxWidth().clickable(onClickLabel = tr("Sayfayı aç"), role = Role.Button, onClick = opener(item.url)).heightIn(min = 56.dp).padding(vertical = 10.dp),
            Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
        ) {
            Text(item.title, style = Type.bodyStrong)
            Small(item.about)
        }
    }
}

@Composable
private fun Person(creator: Creator) = Column(Modifier.padding(vertical = 12.dp), Arrangement.spacedBy(4.dp)) {
    Text(creator.name, style = Type.bodyStrong)
    Small(creator.about)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        creator.links.forEach { link ->
            OutlinedButton(
                opener(link.url), Modifier.heightIn(min = 48.dp).semantics { contentDescription = "${creator.name}, ${link.label}" }, shape = ControlShape,
                border = BorderStroke(1.dp, Tint.line),
            ) { Text(link.label, style = Type.label) }
        }
    }
}
