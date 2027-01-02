package org.bakimgunlugu.core

import java.time.Instant
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlinx.serialization.json.Json

class HealthSourceTest {
    private class Fake(val found: List<HealthLogin> = emptyList(), val values: List<Pair<Instant, Double>> = emptyList()) : HealthRecords {
        override fun apps() = found
        override fun glucose(packageName: String, from: Instant, to: Instant) = values
    }

    private val real = HealthRecords.phone
    private val drip = HealthLogin("com.example.drip", "xDrip+")
    private val at = Instant.parse("2026-12-27T10:00:00Z")

    @AfterTest
    fun reset() { HealthRecords.phone = real }

    @Test
    fun `seker siraya konur, sacma deger reddedilir`() {
        HealthRecords.phone = Fake(values = listOf(at.plusSeconds(300) to 120.4, at to 110.0))
        assertEquals(listOf(110, 120), drip.makeSource().readings(60).map { it.mgdl })
        HealthRecords.phone = Fake(values = listOf(at to 0.0))
        assertEquals(SourceError.SERVICE_CHANGED, assertFailsWith<SourceException> { drip.makeSource().readings(60) }.error)
    }

    @Test
    fun `hesap yerine uygulama secilir`() {
        val draft = SourceDraft.of(null).choose(Vendor.HEALTH)
        val request = assertIs<SourceDraft.Request.People>(draft.also { assert(it.complete) }.request)
        assertEquals(SourceError.NO_PERSON, assertFailsWith<SourceException> { HealthRecords.phone = Fake(); findPeople(request) }.error)
        HealthRecords.phone = Fake(listOf(drip, HealthLogin("com.example.a", "A")))
        assertEquals(listOf("A", "xDrip+"), findPeople(request).map { it.account })
        val saved = SavedSource(drip)
        assertEquals(saved, Json.decodeFromString(SavedSource.serializer(), Json.encodeToString(SavedSource.serializer(), saved)))
        assertEquals(SourceDraft.Request.Login(drip), SourceDraft.of(saved).request)
    }
}
