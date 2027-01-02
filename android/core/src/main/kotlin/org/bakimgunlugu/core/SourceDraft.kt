package org.bakimgunlugu.core

import java.time.Instant

/**
 * Bağlantı ekranındaki alanlar. Bağlı kaynak düzenlenirken şifre yeniden istenmez: boş bırakılırsa ve hesap
 * değişmediyse saklanan kullanılır. iOS'taki karşılığı: SourceDraft.swift.
 */
data class SourceDraft(
    val vendor: Vendor,
    /** Ekranda ve bildirimlerde değerin yanında yazan ad. */
    val name: String,
    /** Kullanıcı adı, e-posta veya Nightscout sitesinin adresi. */
    val account: String,
    val secret: String,
    val region: DexcomRegion,
    private val saved: SavedSource?,
) {
    sealed interface Request {
        data class Login(val login: SourceLogin) : Request
        /** Hesabın takip ettiği kişiler önce sunucudan, Health Connect'e yazan uygulamalar telefondan sorulur. */
        class People(val vendor: Vendor, val email: String, val password: String, val us: Boolean) : Request
        data object InvalidSite : Request
    }

    /** Bir kaynağın şifresi yanlışlıkla ötekine gönderilmesin diye hesap alanları boşalır; ad kalır. */
    fun choose(vendor: Vendor) = if (vendor == this.vendor) this else filled(vendor, name, saved)

    /**
     * Şifre yazılmadıysa kullanılacak giriş. Hesap veya site değiştiyse yoktur; saklanan şifre başka yere gitmez.
     * Reddedilen şifre de yeniden denenmez; hesap kilitlenmesin.
     */
    private val reused: SourceLogin? get() {
        if (secret.isNotEmpty() || saved?.rejected?.needsSignIn == true) return null
        val login = saved?.login?.takeIf { it.vendor == vendor } ?: return null
        return when (login) {
            is DexcomLogin -> login.copy(region = region).takeIf { login.username == account.trim() }
            is LibreLogin -> login.takeIf { it.email == account.trim() }
            is AccountLogin -> login.takeIf { it.email == account.trim() && it.us == us }
            is NightscoutLogin -> login.takeIf { NightscoutLogin.parse(account, "")?.site == it.site }
            is HealthLogin -> login
        }
    }

    private val us get() = region == DexcomRegion.US

    val usesSavedSecret get() = reused != null
    val complete get() = vendor == Vendor.HEALTH || (account.isNotBlank() && (vendor == Vendor.NIGHTSCOUT || secret.isNotEmpty() || usesSavedSecret))

    /** Hesap başkalarını takip eder; ad yazılmazsa hizmetteki ad kullanılır. */
    val asksPerson get() = vendor in listOf(Vendor.LIBRE, Vendor.EVERSENSE, Vendor.MEDTRUM, Vendor.TWIIST)

    val request: Request get() = reused?.let(Request::Login) ?: when (vendor) {
        Vendor.DEXCOM -> Request.Login(DexcomLogin(account.trim(), secret, region))
        Vendor.NIGHTSCOUT -> NightscoutLogin.parse(account, secret)?.let(Request::Login) ?: Request.InvalidSite
        // Pompa hesabı takip hesabı değildir; kişi seçilmez.
        Vendor.TANDEM, Vendor.GLOOKO -> Request.Login(AccountLogin(vendor, account.trim(), secret, us))
        Vendor.LIBRE, Vendor.EVERSENSE, Vendor.MEDTRUM, Vendor.TWIIST, Vendor.HEALTH -> Request.People(vendor, account.trim(), secret, us)
    }

    /** Kişinin yazdığı ad; yazmadıysa null. Aynı hesapta başka biri seçildiyse öncekinin adı ona verilmez. */
    fun chosenName(login: SourceLogin): String? {
        val old = saved?.login
        if (login.vendor == old?.vendor && login.personId != old.personId && name == saved.name) return null
        return name.trim().take(40).ifEmpty { null }
    }

    /** Şifre günlüğe veya hata raporuna yazılmasın. */
    override fun toString() = "SourceDraft"

    companion object {
        fun of(saved: SavedSource?) = filled(saved?.login?.vendor ?: Vendor.DEXCOM, saved?.name.orEmpty(), saved)

        private fun filled(vendor: Vendor, name: String, saved: SavedSource?): SourceDraft {
            val login = saved?.login?.takeIf { it.vendor == vendor }
            return SourceDraft(
                vendor, name, if (login is NightscoutLogin) login.site else login?.account.orEmpty(), secret = "",
                when {
                    login is DexcomLogin -> login.region
                    login is AccountLogin && login.us -> DexcomRegion.US
                    else -> DexcomRegion.OUTSIDE_US
                }, saved,
            )
        }
    }
}

/** Pompa bağlantısı denemesinin sonucu. */
fun pumpResult(log: InsulinLog, vendor: Vendor): String =
    if (log.incomplete) tr("Giriş kabul edildi, ama bazı insülin kayıtları okunamadı.")
    else if (log.to <= log.from) tr("Giriş kabul edildi, ama son 24 saatte insülin kaydı yok. {0}", vendor.emptyNote)
    else tr("Bağlantı çalışıyor. Son 24 saatte {0} bolus var; kayıtlar {1} zamanına kadar geldi.", log.boluses.size, log.untilText)

/** Bağlantı denemesinin sonucu; giriş kabul edildikten sonra yazılır. */
fun connectionResult(readings: List<GlucoseReading>, vendor: Vendor, now: Instant): String {
    val last = readings.lastOrNull() ?: return tr("Giriş kabul edildi, ama son {0} saatte ölçüm yok. {1}", vendor.historyHours, vendor.emptyNote)
    return tr("Bağlantı çalışıyor. Son ölçüm: {0}, {1}.", last.valueText, formatAge(last.ageMinutes(now)))
}
