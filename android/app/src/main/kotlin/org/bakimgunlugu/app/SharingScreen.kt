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
import org.bakimgunlugu.core.Member
import org.bakimgunlugu.core.MemberDraft
import org.bakimgunlugu.core.MemberInput
import org.bakimgunlugu.core.MembersView
import org.bakimgunlugu.core.PermissionInfo
import org.bakimgunlugu.core.SharePreview
import org.bakimgunlugu.core.formatDateTime
import org.bakimgunlugu.core.memberStatus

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
                TopBar("Paylaşım", onClose = model::leave)
                Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 24.dp), gap) {
                    model.message?.let {
                        Problem(it)
                        SecondButton("Yeniden dene", onClick = model::load)
                    }
                    if (view != null) People(model, view) else if (model.message == null) Text("Yükleniyor…", Modifier.padding(8.dp), color = Tint.muted)
                }
            }
        }
    }
}

@Composable
private fun People(model: SharingViewModel, view: MembersView) {
    Panel {
        Heading("Kişiler", style = Type.section)
        PersonRow(view.ownerName, "Günlük sahibi, her şeyi görür", if (model.day.me?.owner == true) model::editName else null)
        view.members.forEach { m ->
            HorizontalDivider(color = Tint.line)
            PersonRow(m.name, about(m), if (m.editable) ({ model.edit(m) }) else null)
        }
        Small("Her kişi kendi şifresini belirler. İzinler yaşa göre kendiliğinden genişlemez; süre dolunca yeniden değerlendirirsiniz.", Modifier.padding(top = 8.dp))
    }
    MainButton("Kişi ekle", onClick = model::add)
    Panel {
        Heading("Erişim geçmişi", style = Type.section)
        val history = model.history
        if (history != null) Column(Modifier.padding(vertical = 10.dp), gap) {
            history.lines.forEach {
                Column {
                    Text("${it.person} ${it.text}")
                    Small(formatDateTime(it.at))
                }
            }
            Small("Aynı saat içindeki tekrarlar tek satırdır. Satırlar ${history.days} gün saklanır, şeker veya doz değeri içermez.")
        }
        Column(Modifier.padding(top = 10.dp)) { SecondButton(if (history == null) "Göster" else "Yenile", !model.busy, model::loadHistory) }
    }
}

private fun about(m: Member) = m.roleName + " · " + if (m.status == "withdrawn") memberStatus[m.status]
    else "${formatDateTime(m.until)} zamanına kadar\n${memberStatus[m.status].orEmpty()}"

@Composable
private fun PersonRow(name: String, note: String, onClick: (() -> Unit)?) = Row(
    Modifier.fillMaxWidth().then(onClick?.let { Modifier.clickable(onClickLabel = "Değiştir", role = Role.Button, onClick = it) } ?: Modifier).heightIn(min = 56.dp).padding(vertical = 8.dp),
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
    FormPage(modifier, draft.saved?.name ?: "Kişi ekle", enabled, model::back, actions = {
        Problem(model.message)
        MainButton(if (model.busy) "Gönderiliyor…" else "Önizle", enabled, model::showPreview)
    }) {
        Text("Rol", style = Type.label)
        Choice(view.roles, role, { it!!.name }, track = false, enabled = enabled, perRow = 2) { model.change(draft.withRole(it!!, view)) }
        Field("Ad (girişte kullanacak)", draft.name, enabled, KeyboardType.Text, KeyboardCapitalization.Words) { model.change(draft.copy(name = it.take(40))) }
        if (role != null) {
            Permissions("Görebilecekleri", view, draft, enabled, false, model::change)
            Permissions("Yapabilecekleri", view, draft, enabled, true, model::change)
            Column {
                Heading("Erişimin bitişi", Modifier.padding(bottom = 6.dp), Type.section)
                WhenFields(draft.date, draft.time, enabled, { model.change(draft.copy(date = it)) }) { model.change(draft.copy(time = it)) }
            }
            Small("${role.name} erişimi en çok ${role.maxDays} gün olabilir. Süre dolunca erişim kendiliğinden kesilir.")
        }
        draft.saved?.let { saved ->
            SecondButton(if (draft.fresh) "Davet kodu al" else "Yeni davet kodu al", enabled, model::invite)
            if (!draft.fresh) Small("Yeni kod, kişinin eski şifresini ve açık oturumlarını geçersiz kılar.")
            if (saved.status != "withdrawn") SecondButton("Erişimi bitir", enabled) { ending = true }
        }
    }
    if (ending) AlertDialog(
        onDismissRequest = { ending = false },
        title = { Text("Erişim bitirilsin mi?") },
        text = { Text("${draft.saved?.name} ilk isteğinde günlükten çıkar. Daha önce gördükleri geri alınamaz.") },
        confirmButton = { TextButton(onClick = { ending = false; model.withdraw() }) { Text("Evet, bitir") } },
        dismissButton = { TextButton(onClick = { ending = false }) { Text("Vazgeç") } },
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
    FormPage(modifier, "${input.name} ne görecek?", enabled, model::back, actions = {
        Problem(model.message)
        MainButton(if (model.busy) "Gönderiliyor…" else if (draft.fresh) "Kaydet ve davet kodu al" else "Kaydet", enabled, model::save)
        SecondButton("Geri dön, değiştir", enabled, model::back)
    }) {
        Text(preview.text)
        preview.lines.forEach { Mark(if (it.shared) "done" else "off", "${it.title}: ${it.answer}", it.text.takeIf { _ -> it.shared }) }
    }
}

@Composable
private fun InvitePage(model: SharingViewModel, name: String, invite: Invite, modifier: Modifier) {
    BackHandler(onBack = model::back)
    FormPage(modifier, "$name için davet kodu", true, model::back, actions = { MainButton("Tamam", onClick = model::back) }) {
        SelectionContainer { Text(invite.code, style = Type.question) }
        Text("Bu kodu yalnız $name ile paylaşın. ${formatDateTime(invite.validUntil)} zamanına kadar, bir kez kullanılır ve bir daha gösterilmez.")
        Text("Giriş ekranında “Davet kodum var”ı seçip kodu ve kendi belirleyeceği şifreyi yazacak. Sonraki girişlerde adını ($name) ve şifresini kullanacak.")
        Small("Telefondan bağlanacaksa sunucunun adresini ve güvenlik kodunu da verin. Sunucu evdeki bilgisayardaysa kişi yalnız aynı ağdayken bağlanabilir.")
    }
}

@Composable
private fun OwnerName(model: SharingViewModel, name: String, modifier: Modifier) {
    val enabled = !model.busy
    BackHandler(onBack = model::back)
    FormPage(modifier, "Görünen adınız", enabled, model::back, actions = {
        Problem(model.message)
        MainButton(if (model.busy) "Gönderiliyor…" else "Kaydet", enabled, model::saveName)
    }) {
        Field("Ad", name, enabled, KeyboardType.Text, KeyboardCapitalization.Words) { model.changeName(it.take(40)) }
        Small("Bakım görevlerinde ve erişim geçmişinde bu ad görünür.")
    }
}
