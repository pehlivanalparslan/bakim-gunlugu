package org.bakimgunlugu.app

import android.content.ActivityNotFoundException
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.bakimgunlugu.core.SignInProvider
import org.bakimgunlugu.core.SignInWays
import org.bakimgunlugu.core.tr

/** Sunucuda açık olan yollar. [emailLabel]: e-posta düğmesinin o ekrandaki işi; null ise düğme yoktur. */
@Composable
internal fun ColumnScope.SignInButtons(flow: SignInFlow, place: SignInPlace, ways: SignInWays, emailLabel: String?) {
    val uri = LocalUriHandler.current
    val start = { provider: SignInProvider ->
        flow.startWith(provider, place) {
            try { uri.openUri(it); true } catch (_: ActivityNotFoundException) { false } catch (_: IllegalArgumentException) { false }
        }
    }
    if (ways.google) BrandButton(Icons.google, tr("Google ile devam et"), !flow.busy) { start(SignInProvider.GOOGLE) }
    if (ways.apple) BrandButton(Icons.apple, tr("Apple ile devam et"), !flow.busy) { start(SignInProvider.APPLE) }
    if (ways.google || ways.apple) Column {
        Tick(tr("Google veya Apple girişim bu telefonda açık kalsın"), flow.keep, !flow.busy) { flow.keep = it }
        Small(tr("Açıkken telefonunuzun kilidini açabilen herkes günlüğü görebilir. Kapatırsanız 30 dakika kullanılmayınca yeniden girersiniz."))
    }
    if (ways.email && emailLabel != null) SecondButton(emailLabel, !flow.busy) { flow.withEmail(place) }
    // Bu ekranlar açıkken hata aşağıda, düğmelerin yanında yazar.
    if (!flow.open) Problem(flow.message)
}

/** Markaların istediği gibi logosu kendi renginde ve beyaz zemindedir; koyu temada da değişmez. */
@Composable
private fun BrandButton(logo: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) = OutlinedButton(
    onClick, Modifier.fillMaxWidth().heightIn(min = tall(52)), enabled, ButtonShape,
    ButtonDefaults.outlinedButtonColors(Color.White, Color(0xFF1F1F1F), Color.White, Color(0xFF6B6B6B)),
    border = BorderStroke(1.dp, Color(0xFF747775)),
) {
    Image(logo, null, Modifier.size(20.dp))
    Spacer(Modifier.width(12.dp))
    Text(label, style = Type.bodyStrong)
}

@Composable
internal fun SignInPages(flow: SignInFlow, modifier: Modifier) {
    BackHandler(onBack = flow::close)
    when (flow.step) {
        SignInFlow.Step.WAYS -> WaysPage(flow, modifier)
        SignInFlow.Step.EMAIL -> EmailPage(flow, modifier)
        SignInFlow.Step.CODE -> CodeEntryPage(flow, modifier)
        SignInFlow.Step.CHECKING -> FormPage(modifier, tr("Giriş"), false, null, actions = {}) { Text(tr("Giriş yapılıyor…")) }
        SignInFlow.Step.NEW -> ProvenAccountPage(flow, modifier)
        SignInFlow.Step.RESET -> ResetPage(flow, modifier)
        SignInFlow.Step.RECOVERY -> RecoveryPage(flow.recoveryCode.orEmpty(), modifier, flow::saved)
        null -> {}
    }
}

@Composable
private fun WaysPage(flow: SignInFlow, modifier: Modifier) {
    val place = flow.place ?: return
    val server = flow.server
    val ways = server?.ways
    val mayOpen = ways?.open == true || place.invite != null
    FormPage(modifier, tr("Giriş"), !flow.busy, flow::close, actions = {
        Problem(flow.message)
        if (server == null && !flow.busy) MainButton(tr("Yeniden dene"), onClick = flow::load)
    }) {
        Small(tr("Sunucu: {0}", place.address))
        if (server == null) Text(if (flow.busy) tr("Sunucuya bağlanılıyor…") else tr("Sunucuya ulaşılamadı."))
        else if (ways == null) Text(tr("Bu sunucuda Google, Apple veya e-postayla giriş açık değil. Kullanıcı adı ve şifreyle girin."))
        else {
            SignInButtons(flow, place, ways, if (mayOpen) tr("E-postayla hesap aç veya şifre yenile") else tr("Şifremi unuttum"))
            Small(if (mayOpen) tr("Hesabınız yoksa sonraki adımda açılır.") else tr("Yeni hesap şimdilik yalnız davetle açılır."))
        }
    }
}

@Composable
private fun EmailPage(flow: SignInFlow, modifier: Modifier) {
    var address by rememberSaveable { mutableStateOf(flow.email) }
    FormPage(modifier, tr("E-postanızı doğrulayın"), !flow.busy, flow::close, actions = {
        Problem(flow.message)
        MainButton(if (flow.busy) tr("Gönderiliyor…") else tr("Kod gönder"), !flow.busy && address.isNotBlank()) { flow.askCode(address) }
    }) {
        Text(tr("Adresinize 8 rakamlı bir kod göndeririz. Hesabınız varsa yeni şifre belirlersiniz, yoksa hesap açarsınız."))
        Field(tr("E-posta"), address, !flow.busy, KeyboardType.Email) { address = it }
    }
}

@Composable
private fun CodeEntryPage(flow: SignInFlow, modifier: Modifier) {
    var code by remember { mutableStateOf("") }
    FormPage(modifier, tr("Kodu yazın"), !flow.busy, flow::close, actions = {
        Problem(flow.message)
        MainButton(tr("Devam"), !flow.busy && code.isNotBlank()) { flow.enterCode(code) }
    }) {
        Text(tr("{0} adresine kod gönderme isteği alındı. Adres uygunsa 8 rakamlı kod birkaç dakika içinde gelir; gereksiz klasörüne de bakın.", flow.email))
        Field(tr("E-postadaki kod"), code, !flow.busy, KeyboardType.Number) { code = it.take(12) }
        SecondButton(if (flow.busy) tr("Gönderiliyor…") else tr("Yeni kod gönder"), !flow.busy) { code = ""; flow.askCode(flow.email) }
        SecondButton(tr("Adresi değiştir"), !flow.busy, flow::changeEmail)
    }
}

/** Şifre, ekranın kaydedilen durumuna yazılmaz. */
private class NewPasswordState {
    var password by mutableStateOf("")
    var again by mutableStateOf("")
    val filled get() = password.isNotEmpty() && again.isNotEmpty()
    val problem get() = if (password.length < 12) tr("Şifre en az 12 karakter olmalı.") else if (password != again) tr("İki şifre aynı değil.") else null
}

@Composable
private fun NewPasswordFields(state: NewPasswordState, enabled: Boolean, keep: Boolean, onKeep: (Boolean) -> Unit) {
    Field(tr("Yeni şifre (en az 12 karakter)"), state.password, enabled, KeyboardType.Password) { state.password = it }
    Field(tr("Yeni şifre, tekrar"), state.again, enabled, KeyboardType.Password) { state.again = it }
    Column {
        Tick(tr("Şifreyi bu telefonda sakla"), keep, enabled, onKeep)
        Small(tr("Saklarsanız telefonunuzun kilidini açabilen herkes günlüğü görebilir. Saklamazsanız 30 dakika kullanılmayınca yeniden sorulur."))
    }
}

/** Doğrulanan kişinin hesabı yok; adını yazıp açar. */
@Composable
private fun ProvenAccountPage(flow: SignInFlow, modifier: Modifier) {
    val result = flow.result ?: return
    val server = flow.server ?: return
    val invite = flow.place?.invite
    val open = server.ways?.open == true
    // Kod yalnız e-posta yolunda girilir.
    val byEmail = flow.email.isNotEmpty()
    val consent = server.consent
    var name by rememberSaveable { mutableStateOf(result.name.orEmpty().take(40)) }
    var code by rememberSaveable { mutableStateOf(invite.orEmpty()) }
    var read by rememberSaveable { mutableStateOf(false) }
    var keep by rememberSaveable { mutableStateOf(false) }
    val fresh = remember { NewPasswordState() }
    var problem by remember { mutableStateOf<String?>(null) }
    val enabled = !flow.busy
    val complete = name.isNotBlank() && (open || code.isNotBlank()) && (!byEmail || fresh.filled) && (consent == null || read)
    FormPage(modifier, tr("Hesabınızı açın"), enabled, flow::close, actions = {
        Problem(problem ?: flow.message)
        MainButton(if (flow.busy) tr("Bağlanılıyor…") else tr("Hesap aç"), enabled && complete) {
            problem = if (byEmail) fresh.problem else null
            if (problem == null) flow.signUp(name, code, fresh.password.takeIf { byEmail }, keep)
        }
    }) {
        result.email?.let { Text(tr("Doğrulanan adres: {0}", it)) }
        if (result.emailInUse) Notice { NoticeText(tr("Bu e-postayla zaten bir hesabınız var. Yeni hesap açmak yerine o hesaba girin; sonra web sayfasında Hesabım bölümündeki \"Giriş yolları\"ndan bu girişi ekleyin.")) }
        Field(tr("Adınız"), name, enabled, KeyboardType.Text, KeyboardCapitalization.Words) { name = it.take(40) }
        if (invite == null) {
            Field(if (open) tr("Davet kodu (varsa)") else tr("Davet kodu"), code, enabled, KeyboardType.Ascii, KeyboardCapitalization.Characters) { code = it }
            if (!open) Small(tr("Yeni hesap şimdilik yalnız davetle açılır. Kodu sizi davet eden kişi verir."))
        }
        if (byEmail) NewPasswordFields(fresh, enabled, keep) { keep = it }
        if (consent != null) {
            Privacy(consent)
            Tick(tr("Aydınlatma metnini okudum."), read, enabled) { read = it }
        }
    }
}

@Composable
private fun ResetPage(flow: SignInFlow, modifier: Modifier) {
    val fresh = remember { NewPasswordState() }
    var keep by rememberSaveable { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    FormPage(modifier, tr("Yeni şifre belirleyin"), !flow.busy, flow::close, actions = {
        Problem(problem ?: flow.message)
        MainButton(if (flow.busy) tr("Gönderiliyor…") else tr("Şifreyi yenile"), !flow.busy && fresh.filled) {
            problem = fresh.problem
            if (problem == null) flow.reset(fresh.password, keep)
        }
    }) {
        Text(tr("{0} adresiyle bir hesabınız var. Yeni şifreyi kaydedince öteki cihazlardaki oturumlar kapanır.", flow.result?.email.orEmpty()))
        NewPasswordFields(fresh, !flow.busy, keep) { keep = it }
    }
}
