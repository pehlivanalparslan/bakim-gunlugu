package org.bakimgunlugu.core

import java.time.Duration
import java.time.Instant

// İnsülin yalnız okunur ve gösterilir. Toplam hesaplanmaz, doz önerilmez; tekilleştirme kuralı arka uçtadır.
// iOS'taki karşılığı: Insulin.swift.

/** İnsülin kaydı da verebilen kaynaklar bunu ayrıca uygular; uygulamayan kaynakta ekranda insülin bölümü olmaz. */
interface InsulinSource : GlucoseSource {
    /**
     * [from] ile [to] arasının kayıtları. Son 24 saat her seferinde baştan okunur; böylece kaynakta
     * sonradan düzeltilen veya silinen kayıt burada da düzelir. Engelleyen çağrıdır.
     */
    fun insulin(from: Instant, to: Instant): InsulinLog
}

data class InsulinLog(
    /** Yeniden eskiye. */
    val boluses: List<Bolus>,
    /** Geçici bazallar ve pompa durdurmaları, yeniden eskiye. Programlı (temel) bazal yalnız Glooko ve Tandem'den gelir. */
    val basals: List<Basal>,
    /** Kaynak bütün kayıtları göndermedi veya bazıları okunamadı. */
    val incomplete: Boolean,
    /** İstenen aralığın başı. Sınırdaki bazal için aralığın biraz dışından kayıt da bulunabilir. */
    val from: Instant,
    /**
     * Kayıtların buraya kadar geldiği bilinir. Canlı kaynakta istenen aralığın sonudur; geç gelen kaynakta son kaydın
     * anıdır ve [from] anından önce de olabilir. Sonrası "doz yok" değil, "bilinmiyor" demektir.
     */
    val to: Instant,
) {
    /** Bundan geride kalan kaydın son dozları bilinmiyor sayılır; sunucu da aynı süreyi kullanır (PumpEvents). */
    fun isLate(now: Instant) = Duration.between(to, now) > Duration.ofMinutes(15)

    /** Kayıtların geldiği son an, günüyle birlikte: geç gelen kaynakta dün veya daha eski olabilir. */
    val untilText get() = formatDayClock(to)

    /** Kayıtlar geride kaldıysa ne zamana kadar bilindiği; değilse null. */
    fun lateText(vendor: Vendor, now: Instant) = when {
        !isLate(now) -> null
        to <= from -> tr("{0} son 24 saat için insülin kaydı vermedi. Verilen dozlar bilinmiyor; pompanın ekranına bakın.", vendor.title)
        else -> tr("Kayıtlar {0} zamanına kadar geldi. Sonraki dozlar bilinmiyor; pompanın ekranına bakın.", untilText)
    }

    /** [now] anında süren geçici bazal veya pompa durdurması. */
    fun currentBasal(now: Instant) = basals.firstOrNull { it.start <= now && (it.end == null || it.end > now) }
}

data class Bolus(
    val id: String,
    val time: Instant,
    /** Kaynağın bildirdiği miktar; null "bilinmiyor" demektir, sıfır değildir. */
    val units: Double?,
    /** İstenen miktar; kaynak ayrıca bildirdiyse. */
    val requested: Double?,
    val automatic: Boolean,
    /** Bir kısmı zamana yayılır; [units] tamamı olmayabilir. */
    val extended: Boolean,
    /** Kaydı Nightscout'a yazan uygulama. */
    val enteredBy: String?,
) {
    val title get() = if (automatic) tr("Otomatik bolus") else if (extended) tr("Yayma bolus") else tr("Bolus")

    val amountText get() = buildString {
        append(units?.let { tr("{0} ünite", formatNumber(it)) } ?: tr("Verilen miktar bilinmiyor"))
        if (requested != null && requested != units) append(tr(" ({0} ünite istenmişti)", formatNumber(requested)))
        if (extended) append(tr(" · yayılan kısım dahil olmayabilir"))
    }
}

data class Basal(
    val id: String,
    val start: Instant,
    /** Planlanan bitiş veya yerine geçen kaydın başlangıcı. Yalnız pompa durdurmasında null olabilir. */
    val end: Instant?,
    val rate: BasalRate,
)

/** Hız, verilmiş miktar değildir; bu yüzden üniteye çevrilmez. */
sealed interface BasalRate {
    data class UnitsPerHour(val value: Double) : BasalRate
    /** Programlı bazala göre değişim; +50 yarı yarıya artış, -100 tamamen kapalı. */
    data class Percent(val change: Double) : BasalRate
    data object Suspended : BasalRate
    data object Unknown : BasalRate

    val text get() = when (this) {
        is UnitsPerHour -> tr("{0} ünite/saat", formatNumber(value))
        is Percent -> tr("programlı bazalın %{0} kadarı", formatNumber(100 + change))
        Suspended -> tr("Pompa durduruldu")
        Unknown -> tr("Hız bilinmiyor")
    }
}
