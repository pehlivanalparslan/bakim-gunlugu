@file:OptIn(ExperimentalLayoutApi::class)

package org.bakimgunlugu.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.EmergencyNumbers
import org.bakimgunlugu.core.Language
import org.bakimgunlugu.core.Place
import org.bakimgunlugu.core.PlaceKind
import org.bakimgunlugu.core.PlacesView
import org.bakimgunlugu.core.Position
import org.bakimgunlugu.core.countryName
import org.bakimgunlugu.core.formatDateTime
import org.bakimgunlugu.core.tr

private fun saved(context: Context) = context.getSharedPreferences("help", Context.MODE_PRIVATE)

/** Telefonun bağlı olduğu şebekenin ülkesi, yoksa son seçilen. */
private fun startCountry(context: Context) = Whereabouts.networkCountry(context) ?: saved(context).getString("country", null) ?: "TR"

private fun dial(context: Context, phone: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", phone.filter { it.isDigit() || it == '+' }, null))) }
        .onFailure { Toast.makeText(context, tr("Bu cihazdan aranamıyor."), Toast.LENGTH_LONG).show() }
}

/**
 * Acil numara, yakındaki hastane ve eczane, randevu yolları. Giriş yapmadan da açılır.
 * [country] seyahat rehberinden seçili ülkeyle açmak için; [find] yoksa yakındakiler listelenmez, yalnız harita bağlantısı görünür.
 */
@Composable
internal fun HelpSheet(country: String? = null, find: (suspend (PlaceKind, Position) -> PlacesView)?, onClose: () -> Unit) =
    BottomSheet(tr("Acil yardım"), onClose) { HelpPanel(country, find) }

@Composable
internal fun HelpPanel(asked: String? = null, find: (suspend (PlaceKind, Position) -> PlacesView)?, locate: suspend (Context) -> Position? = Whereabouts::find) {
    val context = LocalContext.current
    var country by rememberSaveable { mutableStateOf(asked ?: startCountry(context)) }
    var located by rememberSaveable { mutableStateOf(false) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    val number = EmergencyNumbers.of(country)
    Panel {
        MainButton(tr("Acil çağrı: {0}", number ?: EmergencyNumbers.FALLBACK)) { dial(context, number ?: EmergencyNumbers.FALLBACK) }
        Text(tr("Bayılma, nöbet, yutamama, hızlı ve derin soluma, uyku hâli, durmayan kusma: yer aramayın, önce acil numarayı arayın. Yutamayan kişinin ağzına hiçbir şey vermeyin."), Modifier.padding(vertical = 12.dp))
        SecondButton(tr("Bulunduğunuz ülke") + ": " + if (country.isEmpty()) tr("Listede yok") else countryName(country)) { choosing = !choosing }
        if (choosing) Countries {
            country = it
            located = false
            choosing = false
            saved(context).edit().putString("country", it).apply()
        }
        if (located) Small(tr("Ülke konumunuza göre seçildi: {0}.", countryName(country)), Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
        if (number == null) Notice(Modifier.padding(top = 12.dp)) { NoticeText(tr("Bu ülkenin numarasını doğrulayamadık. Çoğu ülkede cep telefonundan 112 acil hattı arar; açılmazsa yanınızdakilere yerel numarayı sorun.")) }
        else if (country != "TR") Small(tr("Numaralar Aralık 2026'da kontrol edildi, değişmiş olabilir. Açılmazsa 112'yi deneyin."), Modifier.padding(top = 8.dp))
    }
    Nearby(country, find, locate) { if (it != country) { country = it; located = true } }
    Appointment(country)
}

/** Sayfanın içinde açılır; alttan açılan ekranın üstüne ikinci bir pencere gelmez. */
@Composable
private fun Countries(onPick: (String) -> Unit) = Column(Modifier.padding(top = 12.dp), gap) {
    var search by rememberSaveable { mutableStateOf("") }
    val language = Locale.forLanguageTag(Language.code)
    val all = remember(Language.code) { EmergencyNumbers.countries().map { it to countryName(it) } }
    Field(tr("Ülke ara"), search, true, KeyboardType.Text, KeyboardCapitalization.Words) { search = it }
    Column {
        (all.filter { search.trim().lowercase(language) in it.second.lowercase(language) } + ("" to tr("Listede yok"))).forEach { (code, name) ->
            Text(name, Modifier.fillMaxWidth().clickable(role = Role.Button) { onPick(code) }.heightIn(min = tall(48)).padding(vertical = 12.dp), style = Type.body)
        }
    }
}

@Composable
private fun Nearby(country: String, find: (suspend (PlaceKind, Position) -> PlacesView)?, locate: suspend (Context) -> Position?, onCountry: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var kind by rememberSaveable { mutableStateOf<PlaceKind?>(null) }
    var view by remember { mutableStateOf<PlacesView?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }

    fun search(next: PlaceKind) {
        val ask = find ?: return
        job?.cancel()
        kind = next
        view = null
        failure = null
        job = scope.launch {
            try {
                val here = locate(context)
                if (here == null) {
                    failure = tr("Konum bulunamadı.")
                    return@launch
                }
                val found = ask(next, here)
                view = found
                found.country?.takeIf { !found.test }?.let(onCountry)
            } catch (e: DiaryException) {
                failure = e.message
            }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.any { it }) kind?.let(::search) else failure = tr("Konum izni verilmedi.")
    }
    Panel {
        Heading(tr("Yakındakiler"), style = Type.section)
        Column(Modifier.padding(top = 12.dp), gap) {
            if (find != null) {
                PlaceKind.entries.forEach { next ->
                    SecondButton(next.title) {
                        if (Whereabouts.allowed(context)) search(next) else {
                            job?.cancel()
                            kind = next
                            view = null
                            failure = null
                            permission.launch(Whereabouts.permissions)
                        }
                    }
                }
                Small(tr("Konumunuz yalnız düğmeye basınca sorulur. Yaklaşık 100 metreye yuvarlanır, adınız ve sağlık verileriniz olmadan arama servisine gönderilir ve saklanmaz."))
            } else Small(tr("Uygulamanın içinde aramak için giriş yapın. Harita girişsiz de açılır; konumunuzu harita uygulaması kullanır."))
            if (job?.isActive == true && view == null && failure == null) Text(tr("Aranıyor…"), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = Tint.muted)
            Problem(failure?.let { "$it " + tr("Haritada arayabilirsiniz.") })
            val shown = view
            val sought = kind
            if (shown != null && sought != null) Results(shown, sought)
            Links {
                Out(tr("Haritada hastane ara"), PlaceKind.HOSPITAL.mapSearch(country))
                Out(tr("Haritada eczane ara"), PlaceKind.PHARMACY.mapSearch(country))
            }
            if (country == "TR") {
                Small(tr("Resmî nöbetçi eczane listesi e-Devlet'tedir: \"TİTCK Nöbetçi Eczane Sorgulama\" diye arayın."))
                Links { Out("e-Devlet", "https://www.turkiye.gov.tr/") }
            }
        }
    }
}

@Composable
private fun ColumnScope.Results(view: PlacesView, kind: PlaceKind) {
    if (view.test) Small(tr("Test verisi: yerler uydurmadır."))
    if (view.onDuty) Text(tr("Şu an nöbetçi olduğu yazan eczaneler. Liste resmî değildir; gitmeden önce arayın."))
    else Notice {
        if (kind == PlaceKind.PHARMACY) {
            if (view.duty == "failed") NoticeText(tr("Nöbetçi listesi alınamadı."), strong = true)
            NoticeText(tr("Bu eczanelerin şu an açık veya nöbetçi olduğu bilinmiyor. Gitmeden önce arayın."))
        } else NoticeText(tr("Hastanenin şu an açık olduğu ve diyabet aciline baktığı bilinmiyor. Durum acilse önce acil numarayı arayın."))
    }
    if (view.places.isEmpty()) Text(tr("Kaynakta yakın bir yer bulunamadı. Bu, yakında olmadığı anlamına gelmez."))
    view.places.forEachIndexed { index, place ->
        if (index > 0) HorizontalDivider(color = Tint.line)
        Found(place, kind)
    }
    if (!view.onDuty && !view.test) {
        Small(tr("Kaynak:") + " © OpenStreetMap. " + tr("Gönüllülerin yazdığı veridir; eksik veya eski olabilir. Uzaklık kuş uçuşudur."))
        Links { Out("© OpenStreetMap", "https://www.openstreetmap.org/copyright") }
    }
}

@Composable
private fun Found(place: Place, kind: PlaceKind) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    val context = LocalContext.current
    val name = place.name ?: kind.unnamed
    Heading(name, style = Type.bodyStrong)
    Small(place.about)
    if (kind == PlaceKind.HOSPITAL) Text(place.emergencyNote)
    place.dutyUntil?.let { Text(tr("Nöbet bitişi: {0}", formatDateTime(it))) }
    place.hours?.let { Small(tr("Kaynakta yazan saatler: {0}", it)) }
    Links {
        place.phone?.let { phone -> LinkButton(phone, tr("{0}, ara", name)) { dial(context, phone) } }
        Out(tr("Yol tarifi"), place.directions, tr("{0}, yol tarifi", name))
    }
}

@Composable
private fun Appointment(country: String) = Panel {
    val context = LocalContext.current
    Heading(tr("Randevu"), style = Type.section)
    Column(Modifier.padding(top = 12.dp), gap) {
        if (country != "TR") {
            Text(tr("Seyahat sağlık sigortanızın yardım hattı anlaşmalı hastaneyi söyler ve çoğu zaman randevuyu da alır. Sigortanız yoksa hastaneyi doğrudan arayın."))
            return@Column
        }
        Text(tr("Devlet hastanesinde doktor ve saat MHRS'de seçilir. MHRS'nin başka uygulamalara açık bir randevu servisi bulunamadığı için buradan yalnız oraya geçilir."))
        Links {
            Out(tr("MHRS'yi aç"), "https://www.mhrs.gov.tr/")
            LinkButton(tr("Alo 182"), tr("Alo 182")) { dial(context, "182") }
        }
        Text(tr("Özel hastanede randevu, hastanenin kendi sitesinden veya telefonundan alınır."))
    }
}

@Composable
private fun Links(content: @Composable () -> Unit) = FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) { content() }

@Composable
private fun LinkButton(label: String, spoken: String, onClick: () -> Unit) = OutlinedButton(
    onClick, Modifier.heightIn(min = tall(48)).semantics { contentDescription = spoken }, shape = ControlShape,
    colors = ButtonDefaults.outlinedButtonColors(contentColor = Tint.text), border = BorderStroke(1.dp, Tint.muted),
) { Text(label, style = Type.label) }

/** Harita uygulaması varsa orada, yoksa tarayıcıda açılır. */
@Composable
internal fun Out(label: String, url: String, spoken: String = label) {
    val browser = LocalUriHandler.current
    val context = LocalContext.current
    LinkButton(label, spoken) {
        runCatching { browser.openUri(url) }.onFailure { Toast.makeText(context, tr("Bağlantı açılamadı. Telefonda bir tarayıcı olmalı."), Toast.LENGTH_LONG).show() }
    }
}
