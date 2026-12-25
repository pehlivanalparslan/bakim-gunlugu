package org.bakimgunlugu.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.bakimgunlugu.core.AccessHistory
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryProblem
import org.bakimgunlugu.core.InvalidEntry
import org.bakimgunlugu.core.Invite
import org.bakimgunlugu.core.Member
import org.bakimgunlugu.core.MemberDraft
import org.bakimgunlugu.core.MemberInput
import org.bakimgunlugu.core.MembersView
import org.bakimgunlugu.core.SharePreview
import org.bakimgunlugu.core.tr

/** Kişiler, izinler, davet ve erişim geçmişi. Yetkiyi sunucu denetler. */
class SharingViewModel(val day: DayViewModel) : ViewModel() {
    private var openedBy by mutableStateOf<String?>(null)
    /** Kişi değişirse veya izin kalkarsa ekran kapanır. */
    val opened get() = openedBy != null && openedBy == day.who && day.may("sharing")
    var view by mutableStateOf<MembersView?>(null)
        private set
    private var job: Job? = null

    var draft by mutableStateOf<MemberDraft?>(null)
        private set
    /** Kaydedilecek bilgi ve sunucunun hazırladığı önizleme; önizlenmeyen paylaşım kaydedilmez. */
    var preview by mutableStateOf<Pair<MemberInput, SharePreview>?>(null)
        private set
    var ownerName by mutableStateOf<String?>(null)
        private set
    /** Kod yalnız bir kez gösterilir ve telefonda saklanmaz. */
    var invite by mutableStateOf<Pair<String, Invite>?>(null)
        private set
    var history by mutableStateOf<AccessHistory?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    val formOpen get() = opened && (draft != null || ownerName != null || invite != null)

    fun open() {
        reset()
        view = null
        history = null
        openedBy = day.who
        load()
    }

    fun leave() {
        reset()
        openedBy = null
        view = null
        history = null
    }

    private fun reset() {
        draft = null
        preview = null
        ownerName = null
        invite = null
        message = null
    }

    fun load() {
        job?.cancel()
        job = viewModelScope.launch {
            try {
                view = day.request { it.members() }
            } catch (e: DiaryException) {
                if (e.problem == DiaryProblem.OTHER) message = e.message
            }
        }
    }

    fun add() { reset(); draft = MemberDraft.new() }
    fun edit(member: Member) { reset(); draft = MemberDraft.of(member, view ?: return) }
    fun editName() { reset(); ownerName = view?.ownerName }
    fun change(next: MemberDraft) { if (!busy) { message = null; draft = next } }
    fun changeName(next: String) { if (!busy) { message = null; ownerName = next } }

    /** Önizlemeden forma, formdan listeye döner. */
    fun back() {
        if (busy) return
        if (preview != null) { preview = null; message = null } else { reset(); load() }
    }

    fun showPreview() = submit {
        val input = checkNotNull(draft).toInput()
        preview = input to day.request { it.previewMember(input) }
    }

    fun save() = submit {
        val draft = checkNotNull(draft)
        val input = checkNotNull(preview).first
        day.request { it.saveMember(draft.id, input) }
        if (draft.fresh) invite(draft.id, input.name) else { reset(); load() }
    }

    fun invite() = submit { checkNotNull(draft?.saved).let { invite(it.id, it.name) } }

    private suspend fun invite(id: String, name: String) {
        val code = day.request { it.inviteMember(id) }
        reset()
        invite = name to code
        load()
    }

    fun withdraw() = submit {
        val id = checkNotNull(draft).id
        day.request { it.withdrawMember(id) }
        reset()
        load()
    }

    fun saveName() = submit {
        val name = checkNotNull(ownerName).trim()
        if (name.isEmpty()) throw InvalidEntry(tr("Adınızı yazın."))
        day.request { it.nameOwner(name) }
        day.ownerRenamed()
        openedBy = day.who
        reset()
        load()
    }

    fun loadHistory() = submit { history = day.request { it.accessHistory() } }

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
                if (e.problem == DiaryProblem.OTHER) message = e.message
            } finally {
                busy = false
            }
        }
    }
}
