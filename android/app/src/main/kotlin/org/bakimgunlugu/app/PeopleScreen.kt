package org.bakimgunlugu.app

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import org.bakimgunlugu.core.ConsentInfo
import org.bakimgunlugu.core.DiaryChoice
import org.bakimgunlugu.core.InviteInfo
import org.bakimgunlugu.core.InviteLink
import org.bakimgunlugu.core.ServerInfo
import org.bakimgunlugu.core.formatDateTime
import org.bakimgunlugu.core.privacyLines
import org.bakimgunlugu.core.text
import org.bakimgunlugu.core.tr

/**
 * Birden çok günlüklü sunucuda, açık olan günlüğün kime ait olduğunu her ekranın ve formun üstünde sürekli yazar. Günlük yalnız form
 * kapalıyken ([free]) değiştirilir. [note]: ekrandaki değer bu günlükten gelmiyorsa uyarı.
 */
@Composable
internal fun Whose(people: PeopleViewModel, free: Boolean, note: String?, content: @Composable ColumnScope.() -> Unit) {
    val person = people.day.person?.takeIf { people.day.state !is DayState.SignedOut }
    if (person == null) return Column(Modifier.background(Tint.background), content = content)
    Column(Modifier.background(Tint.background)) {
        Column(Modifier.fillMaxWidth().background(Tint.accentSoft).statusBarsPadding().padding(start = 20.dp, end = 8.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), gap, Alignment.CenterVertically) {
                Text(tr("Günlük:") + " " + person, Modifier.weight(1f), style = Type.section)
                if (free) TextButton({ people.show(PeopleViewModel.Page.ACCOUNT) }) { Text(if ((people.day.account?.diaries?.size ?: 0) > 1) tr("Günlük değiştir") else tr("Hesabım")) }
            }
            note?.let { Text(it, Modifier.padding(bottom = 10.dp, end = 12.dp), style = Type.secondary) }
        }
        Column(Modifier.weight(1f).consumeWindowInsets(WindowInsets.statusBars), content = content)
    }
}

/** Davet, kurtarma kodu, günlük seçimi, hesap ve açık rıza ekranları. */
@Composable
internal fun PeoplePages(model: PeopleViewModel) {
    val body = Modifier.fillMaxSize().background(Tint.background).systemBarsPadding()
    val day = model.day
    val invitation = day.invitation
    val state = day.state
    LaunchedEffect(invitation, model.hasAccount, day.signIn.open) { if (invitation != null && model.recoveryCode == null && !day.signIn.open) model.look() }
    val code = model.recoveryCode
    when {
        code != null -> RecoveryPage(code, body, model::saved)
        day.signIn.open -> SignInPages(day.signIn, body)
        invitation != null -> InvitedPage(model, invitation, body)
        model.page == PeopleViewModel.Page.CREATE -> CreatePage(model, body)
        model.page == PeopleViewModel.Page.CODE -> CodePage(model, body)
        model.page == PeopleViewModel.Page.ACCOUNT -> AccountPage(model, body)
        state is DayState.Consent -> ConsentPage(model, state.info, body)
        else -> ChoosePage(model, body)
    }
}

@Composable
private fun InvitedPage(model: PeopleViewModel, link: InviteLink, modifier: Modifier) {
    BackHandler(onBack = model::drop)
    val invited = model.invited
    if (invited == null) {
        FormPage(modifier, tr("Davet"), true, model::drop, actions = {
            if (model.refused != null) {
                MainButton(tr("Yeniden dene"), onClick = model::look)
                SecondButton(tr("Vazgeç"), onClick = model::drop)
            }
        }) {
            Small(tr("Sunucu: {0}", link.address))
            if (model.refused == null) Text(tr("Davet açılıyor…")) else Problem(model.refused)
        }
        return
    }
    val (info, server) = invited
    if (model.hasAccount) Accept(model, info, link, modifier) else NewAccount(model, info, server, link, modifier)
}

/** Bu telefonda açık olan hesapla katılma. */
@Composable
private fun Accept(model: PeopleViewModel, info: InviteInfo, link: InviteLink, modifier: Modifier) {
    val login = model.day.login?.name.orEmpty()
    FormPage(modifier, tr("Davetlisiniz"), !model.busy, model::drop, actions = {
        Problem(model.message)
        if (!info.newFamily) MainButton(tr("Katıl"), !model.busy, model::join)
        SecondButton(tr("Vazgeç"), !model.busy, model::drop)
    }) {
        Text(info.text)
        Text(if (info.newFamily) tr("Bu davet yeni hesap içindir ve siz {0} hesabıyla giriş yaptınız. Kullanmak için önce çıkış yapın.", login)
        else tr("{0} hesabıyla katılacaksınız. Bu hesap sizin değilse önce çıkış yapın.", login))
        Small(tr("Sunucu: {0}", link.address))
    }
}

@Composable
private fun NewAccount(model: PeopleViewModel, info: InviteInfo, server: ServerInfo, link: InviteLink, modifier: Modifier) {
    val consent = server.consent
    val ways = server.ways
    val place = SignInPlace(link.address, link.server, link.invite)
    // Google, Apple veya e-posta varsa önce onlar sunulur; kullanıcı adı isteyene açılır.
    var named by rememberSaveable { mutableStateOf(ways == null) }
    var mine by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf(info.name) }
    var login by rememberSaveable { mutableStateOf("") }
    // Şifre, ekranın kaydedilen durumuna yazılmaz.
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var keep by rememberSaveable { mutableStateOf(false) }
    var read by rememberSaveable { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val enabled = !model.busy
    val complete = login.isNotBlank() && password.isNotEmpty() && (mine || name.isNotBlank() && again.isNotEmpty() && (consent == null || read))
    fun send() {
        problem = if (mine) null else if (password.length < 12) tr("Şifre en az 12 karakter olmalı.") else if (password != again) tr("İki şifre aynı değil.") else null
        if (problem == null) if (mine) model.signIn(login, password, keep) else model.signUp(name, login, password, keep)
    }
    if (ways != null && !named && !mine) return FormPage(modifier, tr("Davetlisiniz"), enabled, model::drop, actions = {}) {
        Text(info.text)
        Small(tr("Davet {0} zamanına kadar geçerli.", formatDateTime(info.validUntil)))
        Small(tr("Sunucu: {0}", link.address))
        SignInButtons(model.day.signIn, place, ways, tr("E-posta ile devam et"))
        SecondButton(tr("Kullanıcı adıyla hesap aç")) { named = true }
        if (!info.newFamily) SecondButton(tr("Zaten hesabım var")) { mine = true }
    }
    FormPage(modifier, tr("Davetlisiniz"), enabled, model::drop, actions = {
        Problem(problem ?: model.message)
        MainButton(if (model.busy) tr("Bağlanılıyor…") else if (mine) tr("Giriş yap") else tr("Hesap aç"), enabled && complete, ::send)
    }) {
        Text(info.text)
        Small(tr("Davet {0} zamanına kadar geçerli.", formatDateTime(info.validUntil)))
        Small(tr("Sunucu: {0}", link.address))
        if (mine) {
            Text(tr("Giriş yapın, sonra daveti kabul edin."))
            if (ways != null) SignInButtons(model.day.signIn, place, ways, tr("Şifremi unuttum"))
        } else Field(tr("Adınız"), name, enabled, KeyboardType.Text, KeyboardCapitalization.Words) { name = it.take(40) }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Field(if (mine && ways?.email == true) tr("E-posta veya kullanıcı adı") else tr("Kullanıcı adı"), login, enabled, KeyboardType.Email) { login = it.take(60) }
            if (!mine) Small(tr("Girişte yazarsınız. Örneğin ayse.kaya; harf, rakam, nokta ve tire olabilir."))
        }
        Field(if (mine) tr("Şifre") else tr("Yeni şifre (en az 12 karakter)"), password, enabled, KeyboardType.Password) { password = it }
        if (!mine) Field(tr("Yeni şifre, tekrar"), again, enabled, KeyboardType.Password) { again = it }
        Column {
            Tick(tr("Şifreyi bu telefonda sakla"), keep, enabled) { keep = it }
            Small(tr("Saklarsanız telefonunuzun kilidini açabilen herkes günlüğü görebilir. Saklamazsanız 30 dakika kullanılmayınca yeniden sorulur."))
        }
        if (!mine && consent != null) {
            Privacy(consent)
            Tick(tr("Aydınlatma metnini okudum."), read, enabled) { read = it }
        }
        if (!info.newFamily) SecondButton(if (mine) tr("Yeni hesap aç") else tr("Zaten hesabım var"), enabled) { mine = !mine; named = ways == null; password = ""; again = ""; problem = null }
    }
}

@Composable
internal fun Privacy(info: ConsentInfo) = Panel {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Heading(tr("Aydınlatma metni"), style = Type.section)
        Text(tr("Taslak metin. Hukukçu incelemedi."), style = Type.bodyStrong)
        privacyLines(info).forEach { (title, text) ->
            Column {
                title?.let { Text(it, style = Type.bodyStrong) }
                Small(text)
            }
        }
    }
}

/** Kod yalnız bir kez gösterildiği için kişi kaydettiğini söylemeden geçilmez. */
@Composable
internal fun RecoveryPage(code: String, modifier: Modifier, onDone: () -> Unit) {
    BackHandler {}
    FormPage(modifier, tr("Kurtarma kodunuzu saklayın"), true, null, actions = { MainButton(tr("Kaydettim, devam et"), onClick = onDone) }) {
        Text(tr("Şifrenizi unutursanız hesabınıza bu kodla dönersiniz. Bir daha gösterilmez. Şifre yöneticinize kaydedin veya kağıda yazın; kimseye vermeyin."))
        SelectionContainer { Text(code, style = Type.question) }
    }
}

@Composable
private fun Diaries(diaries: List<DiaryChoice>, opened: String?, onOpen: (DiaryChoice) -> Unit) = Panel {
    diaries.forEachIndexed { index, diary ->
        if (index > 0) HorizontalDivider(color = Tint.line)
        Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { onOpen(diary) }.heightIn(min = 60.dp).padding(vertical = 10.dp)) {
            Text(diary.person, style = Type.section)
            Small(if (diary.id == opened) "${diary.role} · ${tr("Açık")}" else diary.role)
        }
    }
}

/** Girişten sonra, günlük seçilmeden önce. */
@Composable
private fun ChoosePage(model: PeopleViewModel, modifier: Modifier) {
    val account = model.day.account ?: return
    val empty = account.diaries.isEmpty()
    FormPage(modifier, if (empty) tr("Merhaba {0}", account.name) else tr("Kimin günlüğünü açacaksınız?"), true, null, actions = {
        Problem(model.message)
        if (empty && account.mayCreate) MainButton(tr("Yeni günlük kur")) { model.show(PeopleViewModel.Page.CREATE) }
        SecondButton(tr("Hesabım")) { model.show(PeopleViewModel.Page.ACCOUNT) }
    }) {
        if (!empty) Diaries(account.diaries, null, model::open)
        else Text(if (account.mayCreate) tr("Günlük, diyabeti olan bir kişinindir. Kendiniz için veya bakım verdiğiniz kişi için kurun; sonra bakım verenleri davet edersiniz.")
        else tr("Şu anda erişebildiğiniz bir günlük yok. Günlüğün sahibinden yeni bir davet isteyin."))
    }
}

@Composable
private fun AccountPage(model: PeopleViewModel, modifier: Modifier) {
    val login = model.day.login ?: return
    val account = model.day.account
    val uri = LocalUriHandler.current
    BackHandler { model.show(null) }
    FormPage(modifier, tr("Hesabım"), true, { model.show(null) }, actions = { Problem(model.message) }) {
        Small(tr("{0} olarak girdiniz. Sunucu: {1}", login.name, login.address))
        if (account != null && account.diaries.isNotEmpty()) {
            Heading(tr("Günlükler"), style = Type.section)
            Diaries(account.diaries, login.diary, model::open)
        }
        if (account?.mayCreate == true) SecondButton(tr("Yeni günlük kur")) { model.show(PeopleViewModel.Page.CREATE) }
        SecondButton(tr("Davet kodum var")) { model.show(PeopleViewModel.Page.CODE) }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondButton(tr("Hesap işlemlerini web'de aç")) { runCatching { uri.openUri("https://${login.address.removeSuffix(":443")}/") } }
            Small(tr("Şifre değiştirme, onayı geri alma, kayıtları indirme, günlüğü veya hesabı silme ve yeni aile davet etme web sayfasındadır."))
        }
        SecondButton(tr("Çıkış yap")) {
            model.show(null)
            model.day.signOut()
        }
        Disconnect(model.day) { model.show(null) }
    }
}

@Composable
private fun CreatePage(model: PeopleViewModel, modifier: Modifier) {
    var person by rememberSaveable { mutableStateOf("") }
    BackHandler { model.show(null) }
    FormPage(modifier, tr("Yeni günlük"), !model.busy, { model.show(null) }, actions = {
        Problem(model.message)
        MainButton(if (model.busy) tr("Gönderiliyor…") else tr("Günlüğü kur"), !model.busy && person.isNotBlank()) { model.create(person) }
    }) {
        Field(tr("Günlük kimin için?"), person, !model.busy, KeyboardType.Text, KeyboardCapitalization.Words) { person = it.take(40) }
        Small(tr("Örneğin Ece. Davet ettiğiniz kişiler ve kayıt ekranları bu adı gösterir."))
    }
}

@Composable
private fun CodePage(model: PeopleViewModel, modifier: Modifier) {
    var code by remember { mutableStateOf("") }
    val login = model.day.login ?: return
    BackHandler { model.show(null) }
    FormPage(modifier, tr("Davetle katıl"), true, { model.show(null) }, actions = {
        MainButton(tr("Devam"), code.isNotBlank()) { model.receive(InviteLink.parse(code) ?: InviteLink(login.address, login.code, code.trim())) }
    }) {
        Text(tr("Sizi davet eden kişinin gönderdiği kodu veya bağlantının tamamını yazın."))
        Field(tr("Davet kodu"), code, true, KeyboardType.Ascii) { code = it }
    }
}

/** Onaydan önce hiçbir kayıt ekranı açılmaz; sunucu da kabul etmez. Onayı yalnız günlük sahibi verir. */
@Composable
private fun ConsentPage(model: PeopleViewModel, info: ConsentInfo, modifier: Modifier) {
    var health by rememberSaveable { mutableStateOf(false) }
    var abroad by rememberSaveable { mutableStateOf(false) }
    var entitled by rememberSaveable { mutableStateOf(false) }
    val owner = model.day.me?.owner == true
    val enabled = !model.busy
    FormPage(modifier, tr("Aydınlatma ve açık rıza"), enabled, null, actions = {
        Problem(model.message)
        if (owner) MainButton(tr("Onayla"), enabled && health && abroad && entitled) { model.consent(info.version) }
        if (model.day.person != null) SecondButton(tr("Hesabım"), enabled) { model.show(PeopleViewModel.Page.ACCOUNT) }
        else SecondButton(tr("Çıkış yap"), enabled, model.day::signOut)
    }) {
        model.day.person?.let { Text(tr("Günlük:") + " " + it, style = Type.section) }
        Privacy(info)
        if (!owner) Text(tr("Günlük sahibi bu metni onaylayınca sizinle paylaşılan bölümler açılır."))
        else {
            Text(tr("Onaylamak zorunda değilsiniz; onaylamazsanız hiçbir sağlık kaydı alınmaz."))
            Tick(tr("Sağlık verilerimin yukarıdaki amaçlarla saklanmasına ve işlenmesine açık rıza veriyorum."), health, enabled) { health = it }
            Tick(tr("Bu verilerin yukarıda yazan yerde, Türkiye dışında saklanmasına açık rıza veriyorum."), abroad, enabled) { abroad = it }
            Tick(tr("Kayıtlar bana veya velisi ya da vasisi olduğum kişiye ait."), entitled, enabled) { entitled = it }
        }
    }
}

/** Davet bağlantısı: gönderme düğmesi ve kare kod. */
@Composable
internal fun ColumnScope.InviteShare(link: InviteLink) {
    val context = LocalContext.current
    MainButton(tr("Bağlantıyı gönder")) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link.web)
        runCatching { context.startActivity(Intent.createChooser(send, tr("Bakım Günlüğü daveti"))) }
            .onFailure { Toast.makeText(context, tr("Bu telefonda gönderecek uygulama bulunamadı."), Toast.LENGTH_LONG).show() }
    }
    QrCode(link.web, tr("Davet bağlantısının kare kodu"), Modifier.align(Alignment.CenterHorizontally).widthIn(max = 280.dp))
    Small(tr("Kişi yanınızdaysa telefonunun kamerasını kare koda tutması yeterlidir."))
}

/** Koyu temada da beyaz zeminde siyahtır; kameralar tersini okuyamayabilir. */
@Composable
private fun QrCode(text: String, label: String, modifier: Modifier) {
    val code = remember(text) { QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 4)) }
    Canvas(modifier.fillMaxWidth().aspectRatio(1f).semantics { contentDescription = label }) {
        drawRect(Color.White)
        val cell = size.width / code.width
        // Kareler arasında ince çizgi kalmasın.
        for (y in 0 until code.height) for (x in 0 until code.width) if (code[x, y]) drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
    }
}
