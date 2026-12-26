package org.bakimgunlugu.core

import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** Uyarı sınırlarının duruma göre ayrı ayrı saklandığı takımlar. Düşük ve veri yok uyarıları hiçbirinde kapatılamaz. */
enum class AlertProfile {
    DAY, SLEEP, SCHOOL, SPORT;

    val title get() = when (this) {
        DAY -> tr("Olağan")
        SLEEP -> tr("Uyku")
        SCHOOL -> tr("Okul")
        SPORT -> tr("Spor")
    }

    companion object {
        /** Saati gelince kendiliğinden başlayabilenler; saatler çakışırsa önce yazan geçerlidir. */
        val timed = listOf(SLEEP, SCHOOL)
    }
}

/** Her gün [from] ile [to] arası; bitiş dahil değildir ve ertesi güne sarkabilir. İkisi aynıysa hiçbir an kapsanmaz. */
data class ProfileHours(val from: LocalTime, val to: LocalTime) {
    fun contains(time: LocalTime) = if (from <= to) time >= from && time < to else time >= from || time < to
}

/** Kişinin elle geçtiği profil. Unutulmasın diye her zaman bir sonu vardır. */
data class ChosenProfile(val profile: AlertProfile, val until: Instant)

/** [until]: elle seçildiyse biteceği an; saatine göre veya hiç seçim yokken null. */
data class ActiveProfile(val profile: AlertProfile, val until: Instant?)

/** [own]: kişinin değiştirdiği ayarlar. Değiştirilmemiş profil Olağan profilin ayarlarını kullanır. */
data class AlertProfiles(
    val own: Map<AlertProfile, AlertSettings> = emptyMap(),
    val hours: Map<AlertProfile, ProfileHours> = emptyMap(),
    val chosen: ChosenProfile? = null,
) {
    fun settings(profile: AlertProfile) = own[profile] ?: own[AlertProfile.DAY] ?: AlertSettings()

    fun active(now: Instant, zone: ZoneId = ZoneId.systemDefault()): ActiveProfile {
        // Telefonun saati geri alındıysa seçim, verilebilecek en uzun süreden fazla kalmaz.
        chosen?.takeIf { now < it.until && Duration.between(now, it.until) <= longest }?.let { return ActiveProfile(it.profile, it.until) }
        val local = now.atZone(zone)
        val school = local.dayOfWeek !in listOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
        val timed = AlertProfile.timed.firstOrNull { (it != AlertProfile.SCHOOL || school) && hours[it]?.contains(local.toLocalTime()) == true }
        return ActiveProfile(timed ?: AlertProfile.DAY, null)
    }

    fun choose(profile: AlertProfile, hours: Int, now: Instant) = copy(chosen = ChosenProfile(profile, now + Duration.ofHours(hours.toLong())))

    companion object {
        /** Elle seçilen profilin süresi, saat. */
        val lengths = listOf(1, 2, 4, 8)
        private val longest: Duration = Duration.ofHours(lengths.last().toLong())
    }
}
