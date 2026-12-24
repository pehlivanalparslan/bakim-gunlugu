package org.bakimgunlugu.core

import java.time.Duration
import java.util.UUID
import kotlinx.serialization.Serializable

/** contract/openapi.yaml, Me. İzin adları sunucudan gelir; tanınmayan izin yok sayılır. */
@Serializable
data class Me(val id: String, val name: String, val roleName: String, val owner: Boolean, val permissions: List<String> = emptyList(), val until: String? = null) {
    fun may(vararg needed: String) = needed.all { it in permissions }
}

@Serializable data class RoleInfo(val code: String, val name: String, val days: Int, val maxDays: Int, val permissions: List<String>)
@Serializable data class PermissionInfo(val code: String, val name: String, val description: String, val action: Boolean, val needs: List<String> = emptyList())
@Serializable data class MemberInput(val name: String, val role: String, val permissions: List<String>, val until: String)
@Serializable
data class Member(
    val id: String, val name: String, val role: String, val roleName: String, val permissions: List<String>, val until: String, val status: String,
    val invitedUntil: String? = null, val editable: Boolean = false,
)
@Serializable data class MembersView(val now: String, val ownerName: String, val roles: List<RoleInfo>, val permissions: List<PermissionInfo>, val members: List<Member>)
@Serializable data class SharePreview(val text: String, val lines: List<PreviewLine>)
@Serializable data class PreviewLine(val shared: Boolean, val title: String, val answer: String, val text: String)
@Serializable data class Invite(val code: String, val validUntil: String)
/** Kimin neyi ne zaman yaptığı; görev geçmişinde ve erişim geçmişinde aynıdır. */
@Serializable data class HistoryLine(val at: String, val person: String, val text: String)
@Serializable data class AccessHistory(val days: Int, val lines: List<HistoryLine>)

val memberStatus get() = mapOf(
    "new" to tr("Davet edilmedi"), "invited" to tr("Davet bekliyor"), "active" to tr("Erişimi var"), "ending" to tr("Yakında bitiyor, izinleri gözden geçirin"),
    "ended" to tr("Süresi doldu, erişim yok"), "withdrawn" to tr("Erişim bitirildi"),
)

/** Kişi formu. [id] form açılınca bir kez üretilir. Seçenekler, roller ve süre sınırları sunucudan gelir. */
data class MemberDraft(
    val id: String, val saved: Member?, val role: String? = null, val name: String = "", val permissions: List<String> = emptyList(),
    val date: String = "", val time: String = "",
) {
    /** Daha önce davet edilmemişse kaydedince davet kodu alınır. */
    val fresh get() = saved == null || saved.status == "new"

    fun withRole(next: RoleInfo, view: MembersView): MemberDraft {
        val until = formatIso(instantOf(view.now) + Duration.ofDays(next.days.toLong()))
        return copy(role = next.code, permissions = available(next.permissions, view), date = turkeyDay(instantOf(until)), time = formatTime(until))
    }

    /** Seçilen iznin gerektirdikleri birlikte açılır; kapatılana bağlı olanlar birlikte kapanır. */
    fun with(permission: PermissionInfo, on: Boolean, all: List<PermissionInfo>) = copy(
        permissions = if (on) (permissions + permission.code + permission.needs).distinct()
        else permissions.filter { code -> code != permission.code && all.firstOrNull { it.code == code }?.needs?.contains(permission.code) != true },
    )

    fun toInput(): MemberInput {
        val role = role ?: throw InvalidEntry(tr("Rol seçin."))
        if (name.isBlank()) throw InvalidEntry(tr("Kişinin adını yazın."))
        if (permissions.isEmpty()) throw InvalidEntry(tr("En az bir izin seçin."))
        return MemberInput(name.trim(), role, permissions, "${date}T$time:00+03:00")
    }

    companion object {
        fun new() = MemberDraft(UUID.randomUUID().toString(), null)
        fun of(member: Member, view: MembersView) = MemberDraft(member.id, member, member.role, member.name, available(member.permissions, view),
            turkeyDay(instantOf(member.until)), formatTime(member.until))

        /** Kişi kendisinde olmayan izni veremez; sunucu onu seçenek olarak göndermez. */
        private fun available(codes: List<String>, view: MembersView) = codes.filter { code -> view.permissions.any { it.code == code } }
    }
}
