package org.bakimgunlugu.core

import java.time.Duration
import java.time.Instant

/** İlk açılış rehberinin adımları; her biri geçilebilir. */
enum class GuideStep {
    WELCOME, DESIGN, SENSOR, PUMP, PHONE, DIARY, DONE;

    /** Karşılama ve özet sayılmaz: "Adım 2 / 5". */
    val number get() = ordinal.takeIf { this != WELCOME && this != DONE }
    val next get() = entries.getOrElse(ordinal + 1) { DONE }
    val previous get() = entries.getOrNull(ordinal - 1)

    companion object {
        val count get() = entries.size - 2
    }
}

/** "Cihazlarım" ekranında ve rehberde bir bağlantının durumu. */
data class SetupLine(val state: State, val text: String) {
    enum class State { MISSING, WORKING, PROBLEM }
}

fun sensorLine(vendor: Vendor?, last: GlucoseReading?, loaded: Boolean, error: SourceError?, now: Instant): SetupLine = when {
    vendor == null -> SetupLine(SetupLine.State.MISSING, tr("Bağlı değil. Canlı şeker, kilit ekranı ve şeker uyarısı için gerekir."))
    error != null -> SetupLine(SetupLine.State.PROBLEM, error.text(vendor))
    last == null && loaded -> SetupLine(SetupLine.State.PROBLEM, tr("Bağlı ama ölçüm gelmiyor. {0}", vendor.emptyNote))
    last == null -> SetupLine(SetupLine.State.WORKING, tr("Bağlı. İlk ölçüm bekleniyor."))
    last.isStale(now) -> SetupLine(SetupLine.State.PROBLEM,
        tr("Son ölçüm {0}. Sensörün kendi uygulamasında değerin göründüğünü ve internetin açık olduğunu kontrol edin.", formatAge(last.ageMinutes(now))))
    else -> SetupLine(SetupLine.State.WORKING, tr("Çalışıyor. Son ölçüm {0}.", formatAge(last.ageMinutes(now))))
}

/**
 * [vendor], insülin kayıtlarını okuyabilen kaynaktır; yoksa null. Geç gelen kaynakta son dozlar bilinmez.
 * [pen]: kişi kalem kullandığını söyledi; bağlanacak bir şey yoktur ve eksik sayılmaz.
 */
fun pumpLine(vendor: Vendor?, log: InsulinLog?, readAt: Instant?, error: SourceError?, now: Instant, pen: Boolean = false): SetupLine = when {
    vendor == null && pen -> SetupLine(SetupLine.State.WORKING, tr("Elle giriş. Dozlarınızı günlükte \"+\" düğmesiyle yazın."))
    vendor == null -> SetupLine(SetupLine.State.MISSING, tr("Bağlı değil. Dozlar kendiliğinden gelmez; elle yazılır."))
    error != null -> SetupLine(SetupLine.State.PROBLEM, error.text(vendor))
    readAt == null -> SetupLine(SetupLine.State.WORKING, tr("Dozlar {0} üzerinden gelecek. İlk okuma bekleniyor.", vendor.title))
    else -> log?.lateText(vendor, now)?.let { SetupLine(SetupLine.State.PROBLEM, it) } ?: SetupLine(SetupLine.State.WORKING,
        tr("Dozlar {0} üzerinden geliyor. Son okuma {1}.", vendor.title, formatAge(Duration.between(readAt, now).toMinutes().coerceAtLeast(0))))
}

/** Rehberin özetinde şeker uyarısı; açılmadan geçildiyse kapalı olduğu yazar. */
fun alertLine(on: Boolean, allowed: Boolean, sensor: Boolean): SetupLine = when {
    !on -> SetupLine(SetupLine.State.MISSING, tr("Kapalı. Şeker düşünce bildirim gelmez."))
    !allowed -> SetupLine(SetupLine.State.PROBLEM, tr("Bildirim izni kapalı; uyarı gelmez."))
    else -> SetupLine(SetupLine.State.WORKING, if (sensor) tr("Açık. Şeker düşünce bildirim gelir.") else tr("Açık. Sensörü bağlayınca çalışır."))
}

/** Canlı ekranın başında yazan eksikler. Kişinin bilerek geçtiği günlük eksik sayılmaz. */
fun setupGaps(notificationsBlocked: Boolean, diary: SetupLine, diarySkipped: Boolean): List<String> = listOfNotNull(
    tr("Bildirim izni kapalı; değer kilit ekranında görünmez ve uyarı gelmez.").takeIf { notificationsBlocked },
    tr("Günlüğe ulaşılamıyor; ölçümler kaydedilmiyor.").takeIf { diary.state == SetupLine.State.PROBLEM },
    tr("Günlük bağlı değil; kayıt ve rapor yok.").takeIf { diary.state == SetupLine.State.MISSING && !diarySkipped },
)
