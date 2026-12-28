package org.bakimgunlugu.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.bakimgunlugu.core.DexcomRegion
import org.bakimgunlugu.core.SourceDraft
import org.bakimgunlugu.core.Vendor
import org.bakimgunlugu.core.tr

/** Sensör veya pompa için kaynak seçimi, giriş, deneme ve bağlantıyı kesme. Bağlıyken aynı ekran, dolu alanlarla düzenleme için açılır. */
@Composable
internal fun SourceSignIn(model: ConnectionViewModel, modifier: Modifier) =
    if (model.choosingVendor) VendorPage(model, modifier) else SourceForm(model, modifier)

@Composable
private fun VendorPage(model: ConnectionViewModel, modifier: Modifier) {
    BackHandler(onBack = model::closeVendors)
    Column(modifier.verticalScroll(rememberScrollState())) {
        TopBar(if (model.forPump) tr("Pompayı bağlayın") else tr("Kaynak seçin"), Icons.close, tr("Vazgeç"), onClose = model::closeVendors)
        Column(Modifier.padding(horizontal = 20.dp, vertical = 10.dp), Arrangement.spacedBy(18.dp)) {
            Text(if (model.forPump) tr("Pompa kayıtları hangi sistemden gelsin?") else tr("Şeker değeri hangi sistemden gelsin?"), style = Type.section.copy(fontWeight = null))
            Rows {
                Vendor.entries.filter { !model.forPump || it.givesInsulin }.forEachIndexed { i, vendor ->
                    val on = model.login != null && vendor == model.draft.vendor
                    if (i > 0) HorizontalDivider(color = Tint.line)
                    Row(
                        Modifier.fillMaxWidth().selectable(on, role = Role.Button) { model.choose(vendor) }
                            .heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 12.dp),
                        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(vendor.title, style = Type.bodyStrong)
                            Small(vendor.via)
                        }
                        Icon(if (on) Icons.check else Icons.forward, null, Modifier.size(20.dp), if (on) Tint.accent else Tint.muted)
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceForm(model: ConnectionViewModel, modifier: Modifier) {
    val draft = model.draft
    val vendor = draft.vendor
    val enabled = !model.busy
    val connected = model.login
    val health = vendor == Vendor.HEALTH
    val save = if (health) askGlucosePermission(model::save) else model::save
    val check = if (health) askGlucosePermission(model::check) else model::check

    @Composable
    fun Input(label: String, spoken: String, value: String, keyboard: KeyboardType, hint: String, change: (String) -> SourceDraft) =
        InputRow(label, spoken, value, enabled, keyboard, hint) { model.edit(change(it)) }

    @Composable
    fun Secret(label: String, spoken: String, hint: String = "") =
        // Saklanan şifre ekrana getirilmez; boş bırakılırsa onun kullanılacağı yazar.
        Input(label, spoken, draft.secret, KeyboardType.Password, if (draft.usesSavedSecret) tr("değişmedi") else hint) { draft.copy(secret = it) }

    BackHandler(onBack = model::closeSignIn)
    FormPage(modifier, vendor.title, enabled, model::closeSignIn, actions = {
        Problem(model.message)
        val saving = model.busy && !model.checking
        MainButton(if (saving) tr("Bağlanılıyor…") else if (connected == null) tr("Bağlan") else tr("Kaydet"), enabled && draft.complete, save)
    }) {
        // Seçim, uzun formun altında kalıp gözden kaçmasın diye en üsttedir.
        if (model.people.isNotEmpty()) {
            Heading(if (health) tr("Hangi uygulamanın kayıtları okunsun?") else tr("Kimin değeri gösterilsin?"), style = Type.section)
            model.people.forEach { person -> SecondButton(person.person ?: person.account, enabled) { model.choosePerson(person) } }
        }
        Text(vendor.intro, color = Tint.muted, style = Type.section.copy(fontWeight = null))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Rows {
                ChoiceRow(if (model.forPump) tr("Pompa / hesap") else tr("Sensör / hesap"), vendor.title, enabled, model::changeVendor)
            }
            if (connected != null) Small(
                if (model.forPump) tr("Başka bir pompaya geçtiyseniz buradan değiştirin. Günlükteki kayıtlarınız silinmez; dozları günlüğe kaydetmeyi yeni bağlantıda yeniden açın.")
                else tr("Başka bir sensöre geçtiyseniz buradan değiştirin. Günlükteki kayıtlarınız silinmez; ölçümleri günlüğe kaydetmeyi yeni kaynakta yeniden açın."),
                Modifier.padding(horizontal = 4.dp),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Rows {
                Input(tr("İsim"), tr("İsim"), draft.name, KeyboardType.Text, if (draft.asksPerson) tr("servisten gelsin") else tr("isteğe bağlı")) { draft.copy(name = it) }
                if (!health) HorizontalDivider(color = Tint.line)
                when (vendor) {
                    Vendor.HEALTH -> {}
                    Vendor.DEXCOM -> {
                        Input(tr("Kullanıcı adı"), tr("E-posta veya kullanıcı adı"), draft.account, KeyboardType.Email, "ornek@eposta.com") { draft.copy(account = it) }
                        HorizontalDivider(color = Tint.line)
                        Secret(tr("Şifre"), tr("Dexcom şifresi"))
                        HorizontalDivider(color = Tint.line)
                        Region(draft.region, vendor.regions, enabled) { model.edit(draft.copy(region = it)) }
                    }
                    Vendor.LIBRE, Vendor.EVERSENSE, Vendor.MEDTRUM, Vendor.TWIIST, Vendor.TANDEM, Vendor.GLOOKO -> {
                        Input(tr("E-posta"), tr("{0} e-postası", vendor.app), draft.account, KeyboardType.Email, "ornek@eposta.com") { draft.copy(account = it) }
                        HorizontalDivider(color = Tint.line)
                        Secret(tr("Şifre"), tr("{0} şifresi", vendor.app))
                        if (vendor.regions.isNotEmpty()) {
                            HorizontalDivider(color = Tint.line)
                            Region(draft.region, vendor.regions, enabled) { model.edit(draft.copy(region = it)) }
                        }
                    }
                    Vendor.NIGHTSCOUT -> {
                        Input(tr("Site adresi"), tr("Site adresi"), draft.account, KeyboardType.Uri, "https://") { draft.copy(account = it) }
                        HorizontalDivider(color = Tint.line)
                        Secret(tr("Erişim anahtarı"), tr("Erişim anahtarı (gerekiyorsa)"), tr("gerekiyorsa"))
                    }
                }
            }
            Problem(vendor.warnings(model.forPump).joinToString("\n\n").ifEmpty { null })
            Small(vendor.loginNote, Modifier.padding(horizontal = 4.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.lock, null, Modifier.size(18.dp), Tint.muted)
            Small(if (health) tr("Yalnız seçtiğiniz uygulamanın kayıtları okunur. İzni Health Connect'ten istediğiniz an kapatabilirsiniz.") else tr("Giriş bilgisi yalnız bu telefonda, şifrelenmiş olarak saklanır ve yalnız seçtiğiniz kaynağa gönderilir."))
        }
        SecondButton(
            if (model.checking) tr("Deneniyor…") else if (model.checked == null) tr("Bağlantıyı dene") else tr("Tekrar dene"),
            enabled && draft.complete, check,
        )
        model.checked?.let {
            Row(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(10.dp)) {
                Icon(Icons.check, null, Modifier.size(20.dp), Tint.accent)
                Text(it)
            }
        }
        connected?.let {
            Heading(tr("Şu anki bağlantı"), style = Type.section)
            Small("${it.vendor.title} · ${it.account}")
            SignOut(model)
        }
    }
}

@Composable
private fun SignOut(model: ConnectionViewModel) {
    var asking by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    SecondButton(tr("Bağlantıyı kes"), enabled = !model.busy) { asking = true }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text(tr("Bağlantı kesilsin mi?")) },
        confirmButton = {
            TextButton(onClick = {
                asking = false
                failed = !model.signOut()
                if (!failed) model.closeSignIn()
            }) { Text(tr("Kes ve girişi sil")) }
        },
        dismissButton = { TextButton(onClick = { asking = false }) { Text(tr("Vazgeç")) } },
    )
    if (failed) Problem(tr("Giriş bilgisi silinemedi. Yeniden deneyin."))
}

/** Alt alta satırlardan oluşan kart. */
@Composable
private fun Rows(content: @Composable ColumnScope.() -> Unit) = Panel(padding = PaddingValues(0.dp), content = content)

/** Solda etiket, sağda alan; büyük yazıda alan etiketin altına iner. */
@Composable
private fun LabeledRow(label: String, modifier: Modifier, content: @Composable (Modifier) -> Unit) {
    val row = modifier.fillMaxWidth().heightIn(min = tall(58)).padding(horizontal = 16.dp, vertical = 8.dp)
    // Etiketi alanın kendisi okur; iki kez okunmasın.
    val name: @Composable (Modifier) -> Unit = { Text(label, it.semantics { hideFromAccessibility() }, style = Type.section.copy(fontWeight = null)) }
    if (largeText()) Column(row, Arrangement.Center) {
        name(Modifier)
        content(Modifier.fillMaxWidth())
    } else Row(row, gap, Alignment.CenterVertically) {
        name(Modifier.width(126.dp))
        content(Modifier.weight(1f))
    }
}

@Composable
private fun InputRow(label: String, spoken: String, value: String, enabled: Boolean, keyboard: KeyboardType, hint: String, onChange: (String) -> Unit) {
    val style = Type.section.copy(fontWeight = null, color = Tint.text)
    val focus = remember { FocusRequester() }
    // Satırın her yerine dokununca yazmaya başlanır.
    LabeledRow(label, Modifier.pointerInput(enabled) { detectTapGestures { if (enabled) focus.requestFocus() } }) { modifier ->
        BasicTextField(
            value, onChange, modifier.focusRequester(focus).semantics { contentDescription = spoken }, enabled,
            textStyle = style, singleLine = true, cursorBrush = SolidColor(Tint.accent),
            keyboardOptions = KeyboardOptions(
                if (keyboard == KeyboardType.Text) KeyboardCapitalization.Words else KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = keyboard),
            visualTransformation = if (keyboard == KeyboardType.Password) PasswordVisualTransformation() else VisualTransformation.None,
            decorationBox = { field ->
                Box(Modifier.heightIn(min = 40.dp), Alignment.CenterStart) {
                    if (value.isEmpty()) Text(hint, color = Tint.muted, style = style.copy(color = Tint.muted), maxLines = 1)
                    field()
                }
            },
        )
    }
}

@Composable
internal fun ChoiceRow(label: String, value: String, enabled: Boolean, onClick: () -> Unit) =
    LabeledRow(label, Modifier.clickable(enabled, role = Role.Button, onClick = onClick).semantics(mergeDescendants = true) { contentDescription = label }) { modifier ->
        Row(modifier, Arrangement.spacedBy(8.dp, Alignment.End), Alignment.CenterVertically) {
            Text(value, Modifier.weight(1f, fill = false), color = Tint.muted, style = Type.section.copy(fontWeight = null), textAlign = TextAlign.End)
            Icon(Icons.forward, null, Modifier.size(18.dp), Tint.muted)
        }
    }

@Composable
private fun Region(region: DexcomRegion, choices: List<DexcomRegion>, enabled: Boolean, onSelect: (DexcomRegion) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        ChoiceRow(tr("Bölge"), region.title, enabled) { open = true }
        DropdownMenu(open, { open = false }, containerColor = Tint.surface) {
            choices.forEach {
                DropdownMenuItem(
                    { Text(it.title, style = Type.section.copy(fontWeight = null)) },
                    onClick = {
                        open = false
                        onSelect(it)
                    },
                    trailingIcon = if (it == region) { { Icon(Icons.check, tr("Seçili"), Modifier.size(18.dp), Tint.accent) } } else null,
                )
            }
        }
    }
}
