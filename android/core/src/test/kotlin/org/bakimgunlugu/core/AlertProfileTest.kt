package org.bakimgunlugu.core

import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals

class AlertProfileTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    /** 2026-12-25 cuma, 26 cumartesi, 28 pazartesi. */
    private fun at(day: Int, time: String): Instant = LocalDateTime.parse("2026-12-${day}T$time").atZone(zone).toInstant()
    private fun hours(from: String, to: String) = ProfileHours(LocalTime.parse(from), LocalTime.parse(to))
    private val timed = AlertProfiles(hours = mapOf(AlertProfile.SLEEP to hours("23:00", "07:00"), AlertProfile.SCHOOL to hours("08:30", "15:30")))
    private fun AlertProfiles.at(day: Int, time: String): AlertProfile = active(this@AlertProfileTest.at(day, time), zone).profile

    @Test fun `saatine göre başlar, gece yarısını aşar, okul yalnız hafta içidir`() {
        assertEquals(AlertProfile.DAY, AlertProfiles().at(25, "02:00"))
        assertEquals(AlertProfile.DAY, timed.at(25, "22:59"))
        assertEquals(AlertProfile.SLEEP, timed.at(25, "23:00"))
        assertEquals(AlertProfile.SLEEP, timed.at(26, "06:59"))
        assertEquals(AlertProfile.DAY, timed.at(26, "07:00"))
        assertEquals(AlertProfile.SCHOOL, timed.at(25, "08:30"))
        assertEquals(AlertProfile.DAY, timed.at(25, "15:30"))
        assertEquals(AlertProfile.DAY, timed.at(26, "10:00"))
        assertEquals(AlertProfile.SCHOOL, timed.at(28, "10:00"))
        assertEquals(AlertProfile.DAY, AlertProfiles(hours = mapOf(AlertProfile.SLEEP to hours("23:00", "23:00"))).at(25, "23:00"))
    }

    @Test fun `elle seçilen saatine göre olanı geçer ve kendiliğinden biter`() {
        val sport = timed.choose(AlertProfile.SPORT, 2, at(25, "14:00"))
        assertEquals(ActiveProfile(AlertProfile.SPORT, at(25, "16:00")), sport.active(at(25, "15:00"), zone))
        assertEquals(AlertProfile.DAY, sport.at(25, "16:00"))
        assertEquals(AlertProfile.SLEEP, sport.at(25, "23:30"))
        // Telefonun saati geri alınırsa seçim günlerce sürmez.
        assertEquals(AlertProfile.DAY, sport.at(24, "16:00"))
    }

    @Test fun `değiştirilmeyen profil olağan sınırları kullanır`() {
        val usual = AlertSettings(low = 65, high = 250)
        val sport = AlertSettings(low = 80)
        val profiles = AlertProfiles(own = mapOf(AlertProfile.DAY to usual, AlertProfile.SPORT to sport))
        assertEquals(usual, profiles.settings(AlertProfile.SLEEP))
        assertEquals(sport, profiles.settings(AlertProfile.SPORT))
        assertEquals(AlertSettings(), AlertProfiles().settings(AlertProfile.SCHOOL))
    }
}
