package org.bakimgunlugu.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.bakimgunlugu.core.Invite
import org.bakimgunlugu.core.InviteLink
import org.bakimgunlugu.core.Member
import org.bakimgunlugu.core.MemberDraft
import org.bakimgunlugu.core.MemberInput
import org.bakimgunlugu.core.MembersView
import org.bakimgunlugu.core.PermissionInfo
import org.bakimgunlugu.core.SharePreview
import org.bakimgunlugu.core.formatDateTime
import org.bakimgunlugu.core.memberStatus
import org.bakimgunlugu.core.tr

/** Kişiler, izinler, davet ve erişim geçmişi. */
@Composable
internal fun SharingScreen(model: SharingViewModel, modifier: Modifier) {
    val view = model.view
    val draft = model.draft
    val preview = model.preview
    val invite = model.invite
    val ownerName = model.ownerName
    when {
        invite != null -> InvitePage(model, invite.first, invite.second, modifier)
        preview != null && draft != null -> PreviewPage(model, draft, preview.first, preview.second, modifier)
        view != null && draft != null -> MemberForm(model, view, draft, modifier)
        ownerName != null -> OwnerName(model, ownerName, modifier)
        else -> {
            BackHandler(onBack = model::leave)
            Column(modifier.verticalScroll(rememberScrollState())) {
                TopBar(tr("Paylaşım"), onClose = model::leave)
                Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 24.dp), gap) {
                    model.message?.let {
                        Problem(it)
                        SecondButton(tr("Yeniden dene"), onClick = model::load)
                    }
                    if (view != null) People(model, view) else if (model.message == null) Text(tr("Yükleniyor…"), Modifier.padding(8.dp), color = Tint.muted)
                }
            }
        }
    }
}

@Composable
private fun People(model: SharingViewModel, view: MembersView) {
    Panel {
        Heading(tr("Kişiler"), style = Type.section)
        PersonRow(view.ownerName, tr("Günlük sahibi, her şeyi görür"), if (model.day.me?.owner == true) model::editName else null)
        view.members.forEach { m ->
            HorizontalDivider(color = Tint.line)
            PersonRow(m.name, about(m), if (m.editable) ({ model.edit(m) }) else null)
        }
        Small(tr("Her kişi kendi şifresini belirler. İzinler yaşa göre kendiliğinden genişlemez; süre dolunca yeniden değerlendirirsiniz."), Modifier.padding(top = 8.dp))
    }
    MainButton(tr("Kişi ekle"), onClick = model::add)
    Panel {
        Heading(tr("Erişim geçmişi"), style = Type.section)
        val history = model.history
        if (history != null) Column(Modifier.padding(vertical = 10.dp), gap) {
            history.lines.forEach {
                Column {
                    Text("${it.person} ${it.text}")
                    Small(formatDateTime(it.at))
                }
            }
            Small(tr("Aynı saat içindeki tekrarlar tek satırdır. Satırlar {0} gün saklanır, şeker veya doz değeri içermez.", history.days))
        }
        Column(Modifier.padding(top = 10.dp)) { SecondButton(if (history == null) tr("Göster") else tr("Yenile"), !model.busy, model::loadHistory) }
    }
}

private fun about(m: Member) = m.roleName + " · " + if (m.status == "withdrawn") memberStatus[m.status]
    else tr("{0} zamanına kadar\n{1}", formatDateTime(m.until), memberStatus[m.status].orEmpty())

@Composable
private fun PersonRow(name: String, note: String, onClick: (() -> Unit)?) = Row(
    Modifier.fillMaxWidth().then(onClick?.let { Modifier.clickable(onClickLabel = tr("Değiştir"), role = Role.Button, onClick = it) } ?: Modifier).heightIn(min = 56.dp).padding(vertical = 8.dp),
    gap, Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(name, style = Type.bodyStrong)
        Small(note)
    }
    if (onClick != null) Icon(Icons.forward, null, Modifier.size(18.dp), Tint.muted)
}

@Composable
private fun MemberForm(model: SharingViewModel, view: MembersView, draft: MemberDraft, modifier: Modifier) {
    var ending by remember { mutableStateOf(false) }
    val enabled = !model.busy
    val role = view.roles.firstOrNull { it.code == draft.role }
    BackHandler(onBack = model::back)
    FormPage(modifier, draft.saved?.name ?: tr("Kişi ekle"), enabled, model::back, actions = {
        Problem(model.message)
        MainButton(if (model.busy) tr("Gönderiliyor…") else tr("Önizle"), enabled, model::showPreview)
    }) {
        Text(tr("Rol"), style = Type.label)
        Choice(view.roles, role, { it!!.name }, track = false, enabled = enabled, perRow = 2) { model.change(draft.withRole(it!!, view)) }
        Field(tr("Ad (girişte kullanacak)"), draft.name, enabled, KeyboardType.Text, KeyboardCapitalization.Words) { model.change(draft.copy(name = it.take(40))) }
        if (role != null) {
            Permissions(tr("Görebilecekleri"), view, draft, enabled, false, model::change)
            Permissions(tr("Yapabilecekleri"), view, draft, enabled, true, model::change)
            Column {
                Heading(tr("Erişimin bitişi"), Modifier.padding(bottom = 6.dp), Type.section)
                WhenFields(draft.date, draft.time, enabled, { model.change(draft.copy(date = it)) }) { model.change(draft.copy(time = it)) }
            }
            Small(tr("{0} erişimi en çok {1} gün olabilir. Süre dolunca erişim kendiliğinden kesilir.", role.name, role.maxDays))
        }
        draft.saved?.let { saved ->
            SecondButton(if (draft.fresh) tr("Davet kodu al") else tr("Yeni davet kodu al"), enabled, model::invite)
            if (!draft.fresh) Small(tr("Yeni kod, kişinin eski şifresini ve açık oturumlarını geçersiz kılar."))
            if (saved.status != "withdrawn") SecondButton(tr("Erişimi bitir"), enabled) { ending = true }
        }
    }
    if (ending) AlertDialog(
        onDismissRequest = { ending = false },
        title = { Text(tr("Erişim bitirilsin mi?")) },
        text = { Text(tr("{0} ilk isteğinde günlükten çıkar. Daha önce gördükleri geri alınamaz.", draft.saved?.name)) },
        confirmButton = { TextButton(onClick = { ending = false; model.withdraw() }) { Text(tr("Evet, bitir")) } },
        dismissButton = { TextButton(onClick = { ending = false }) { Text(tr("Vazgeç")) } },
    )
}

@Composable
private fun Permissions(title: String, view: MembersView, draft: MemberDraft, enabled: Boolean, action: Boolean, onChange: (MemberDraft) -> Unit) {
    val shown = view.permissions.filter { it.action == action }
    if (shown.isEmpty()) return
    Column {
        Heading(title, style = Type.section)
        shown.forEach { p -> PermissionRow(p, p.code in draft.permissions, enabled) { onChange(draft.with(p, it, view.permissions)) } }
    }
}

@Composable
private fun PermissionRow(permission: PermissionInfo, on: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(on, enabled = enabled, role = Role.Checkbox, onValueChange = onChange).heightIn(min = 56.dp).padding(vertical = 6.dp),
    gap, Alignment.CenterVertically,
) {
    Checkbox(on, onCheckedChange = null, enabled = enabled)
    Column(Modifier.weight(1f)) {
        Text(permission.name)
        Small(permission.description)
    }
}

@Composable
private fun PreviewPage(model: SharingViewModel, draft: MemberDraft, input: MemberInput, preview: SharePreview, modifier: Modifier) {
    val enabled = !model.busy
    BackHandler(onBack = model::back)
    FormPage(modifier, tr("{0} ne görecek?", input.name), enabled, model::back, actions = {
        Problem(model.message)
        MainButton(if (model.busy) tr("Gönderiliyor…") else if (draft.fresh) tr("Kaydet ve davet kodu al") else tr("Kaydet"), enabled, model::save)
        SecondButton(tr("Geri dön, değiştir"), enabled, model::back)
    }) {
        Text(preview.text)
        preview.lines.forEach { Mark(if (it.shared) "done" else "off", "${it.title}: ${it.answer}", it.text.takeIf { _ -> it.shared }) }
    }
}

@Composable
private fun InvitePage(model: SharingViewModel, name: String, invite: Invite, modifier: Modifier) {
    BackHandler(onBack = model::back)
    FormPage(modifier, tr("{0} için davet kodu", name), true, model::back, actions = { MainButton(tr("Tamam"), onClick = model::back) }) {
        SelectionContainer { Text(invite.code, style = Type.question) }
        Text(tr("Bu kodu yalnız {0} ile paylaşın. {1} zamanına kadar, bir kez kullanılır ve bir daha gösterilmez.", name, formatDateTime(invite.validUntil)))
        val login = model.day.login
        login?.let { InviteShare(InviteLink(it.address, it.code, invite.code)) }
        if (login?.many == true) Text(tr("Bağlantıyı açan kişi kendi hesabını açar veya var olan hesabıyla katılır. Bağlantı açılmazsa giriş ekranında “Davet kodum var”ı seçip kodu yazar."))
        else Text(tr("Giriş ekranında “Davet kodum var”ı seçip kodu ve kendi belirleyeceği şifreyi yazacak. Sonraki girişlerde adını ({0}) ve şifresini kullanacak.", name))
        if (login?.code?.isNotEmpty() != false) Small(tr("Telefondan bağlanacaksa sunucunun adresini ve güvenlik kodunu da verin. Sunucu evdeki bilgisayardaysa kişi yalnız aynı ağdayken bağlanabilir."))
    }
}

@Composable
private fun OwnerName(model: SharingViewModel, name: String, modifier: Modifier) {
    val enabled = !model.busy
    BackHandler(onBack = model::back)
    FormPage(modifier, tr("Görünen adınız"), enabled, model::back, actions = {
        Problem(model.message)
        MainButton(if (model.busy) tr("Gönderiliyor…") else tr("Kaydet"), enabled, model::saveName)
    }) {
        Field(tr("Ad"), name, enabled, KeyboardType.Text, KeyboardCapitalization.Words) { model.changeName(it.take(40)) }
        Small(tr("Bakım görevlerinde ve erişim geçmişinde bu ad görünür."))
    }
}
