package org.bakimgunlugu.app

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.activity.compose.BackHandler
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import java.io.File
import java.time.Instant
import org.bakimgunlugu.core.CardView
import org.bakimgunlugu.core.CareView
import org.bakimgunlugu.core.OfflineCard
import org.bakimgunlugu.core.contactRoles
import org.bakimgunlugu.core.formatDateTime
import org.bakimgunlugu.core.formatFieldDate
import org.bakimgunlugu.core.formatNumber
import org.bakimgunlugu.core.planStatus
import org.bakimgunlugu.core.sameAccount
import org.bakimgunlugu.core.tr

/** Acil durum kartının internetsiz kopyası. Kişi açarsa şifreli saklanır; süresi dolunca veya bağlantı kalkınca silinir. */
object OfflineCards {
    // Testlerde değiştirilir.
    internal var openStore: (Context) -> CredentialStore<OfflineCard> =
        { CredentialStore(File(it.applicationContext.noBackupFilesDir, "card"), OfflineCard.serializer()) }

    private fun settings(context: Context) = context.getSharedPreferences("card", Context.MODE_PRIVATE)
    fun isOn(context: Context) = settings(context).getBoolean("on", false)

    /** Telefonda tek kart durur; birden çok günlüklü sunucuda hangisinin olduğu. */
    fun isOnFor(context: Context, address: String) = isOn(context) && openStore(context).load()?.let { !sameAccount(it.address, address) || it.address == address } != false

    fun turnOn(context: Context, address: String, view: CareView, person: String? = null) {
        settings(context).edit { putBoolean("on", true) }
        if (person != null) openStore(context).delete()
        update(context, address, view, person)
    }

    fun turnOff(context: Context) {
        settings(context).edit { clear() }
        openStore(context).delete()
    }

    /** Erişimi biten veya silinen günlüğün kartı kalmaz. */
    fun keepOnly(context: Context, addresses: Set<String>) {
        val saved = openStore(context).load() ?: return
        if (saved.address !in addresses) update(context, null, null)
    }

    /** Başka günlüğe geçilir veya bağlantı kalkarsa ([address] null) kopya ve izin silinir. Aynı hesabın öteki günlüğü açıkken durur. */
    fun update(context: Context, address: String?, view: CareView?, person: String? = null) {
        if (!isOn(context)) return
        val saved = openStore(context).load()
        if (address != null && saved != null && saved.address != address && sameAccount(saved.address, address)) return
        if (address == null || saved != null && saved.address != address) return turnOff(context)
        // Kart artık paylaşılmıyorsa telefonda da kalmaz.
        if (view != null && "card" in view.hidden) return turnOff(context)
        if (view != null) runCatching { openStore(context).save(OfflineCard(address, view.now, view.card, person.orEmpty())) }
    }

    /** Süresi dolan kopya açılmaz ve silinir. */
    fun load(context: Context, now: Instant = Instant.now()): OfflineCard? {
        if (!isOn(context)) return null
        val saved = openStore(context).load() ?: return null
        if (saved.canOpen(now)) return saved
        openStore(context).delete()
        return null
    }
}

@Composable
internal fun OfflineCardPage(saved: OfflineCard, now: Instant, modifier: Modifier, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    Column(modifier.verticalScroll(rememberScrollState())) {
        TopBar(tr("Acil durum kartı"), onClose = onClose)
        Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 24.dp), gap) {
            if (saved.person.isNotEmpty()) Text(tr("Günlük:") + " " + saved.person, Modifier.padding(horizontal = 8.dp), style = Type.section)
            Small(tr("İnternetsiz kopya. Son eşitleme {0}. Sonraki değişiklikler burada görünmez.", formatDateTime(saved.syncedAt)), Modifier.padding(horizontal = 8.dp))
            if (saved.clockWrong(now)) Problem(tr("Telefonun saati yanlış olabilir; planın geçerliliğini kontrol edin."))
            Panel { Column(verticalArrangement = gap) { CardContent(saved.card, saved.status(now)) } }
        }
    }
}

/** Kartın kendisi; internetli ve internetsiz ekranda aynıdır. */
@Composable
internal fun ColumnScope.CardContent(view: CardView, status: String) {
    val card = view.card
    Text(tr("{0}, Tip 1 diyabetli.", card?.name ?: tr("Adı yazılmadı")), style = Type.bodyStrong)
    val plan = tr("Plan: {0}", planStatus[status] ?: tr("Durumu bilinmiyor"))
    if (status == "ok") Small(plan) else Problem(plan)
    listOf(
        tr("Kilo") to card?.weightKg?.let { "${formatNumber(it)} kg" }, tr("Cihazlar") to card?.devices, tr("Glukagon") to card?.glucagon, tr("Malzeme") to card?.supplies, tr("Not") to card?.notes,
        tr("Planı onaylayan") to card?.approvedBy, tr("Onay tarihi") to card?.approvedOn?.let(::formatFieldDate), tr("Geçerlilik sonu") to card?.validUntil?.let(::formatFieldDate),
        tr("Son güncelleme") to card?.updatedAt?.let(::formatDateTime),
    ).forEach { (label, value) -> value?.let { Text("$label: $it") } }
    view.sections.forEach { section ->
        Heading(section.title, style = Type.bodyStrong)
        section.steps.forEachIndexed { index, step -> Text("${index + 1}. $step") }
    }
    card?.contacts?.forEach { Call(it.name + it.role?.let { role -> contactRoles[role] }?.let { role -> " ($role)" }.orEmpty(), it.phone) }
    Call(tr("Acil çağrı"), "112")
}
