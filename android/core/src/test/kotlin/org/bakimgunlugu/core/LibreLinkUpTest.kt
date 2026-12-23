package org.bakimgunlugu.core

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val ADA = "11111111-1111-1111-1111-111111111111"
private const val DENIZ = "22222222-2222-2222-2222-22222222222a"
/** "abc" metninin bilinen SHA-256 özeti. */
private const val ABC_HASH = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

private val loggedIn = """{"status":0,"data":{"user":{"id":"abc"},"authTicket":{"token":"anahtar","expires":1,"duration":1}}}""" to 200
private val onePerson = """{"status":0,"data":[{"patientId":"$ADA","firstName":"Ada","lastName":"Örnek"}]}""" to 200
private fun redirect(region: String) = """{"status":0,"data":{"redirect":true,"region":"$region"}}""" to 200

private fun signIn(fake: Fake) = LibreLogin.signIn("ornek@example.com", "gizli", fake)

private fun stamp(time: Instant) =
    DateTimeFormatter.ofPattern("M/d/yyyy h:mm:ss a", Locale.US).withZone(ZoneOffset.UTC).format(time)
private fun item(time: String, value: Int, extra: String = "") =
    """{"FactoryTimestamp":"$time","Timestamp":"1/1/2020 1:00:00 AM","ValueInMgPerDl":$value$extra}"""
private fun parse(latest: String, vararg graph: String) = libreReadings(
    sourceJson.decodeFromString(
        LibreGraph.serializer(), """{"connection":{"glucoseMeasurement":$latest},"graphData":[${graph.joinToString(",")}]}""",
    ),
)

class LibreLinkUpTest {
    @Test fun `bölgeye yönlenir ve kişiyi bulur`() {
        val fake = Fake(redirect("DE"), loggedIn, onePerson)
        val login = signIn(fake).single()
        assertEquals("Ada Örnek", login.person)
        assertEquals("ornek@example.com", login.account)
        assertEquals(
            listOf(
                "https://api-eu.libreview.io/llu/auth/login", "https://api-de.libreview.io/llu/auth/login",
                "https://api-de.libreview.io/llu/connections",
            ),
            fake.requests.map { it.url },
        )
        assertEquals("""{"email":"ornek@example.com","password":"gizli"}""", fake.requests[1].body)
        assertEquals("Bearer anahtar", fake.requests[2].headers["Authorization"])
        assertEquals(ABC_HASH, fake.requests[2].headers["Account-Id"])
        assertTrue(fake.requests.all { "version" in it.headers && "product" in it.headers })
        assertFalse("gizli" in sourceJson.encodeToString(SavedSource.serializer(), SavedSource(login)))
    }

    @Test fun `şifre başka alan adına gitmez`() {
        listOf("kotu.example/", "de.kotu", "", "x@y", "çok").forEach { region ->
            val fake = Fake(redirect(region), loggedIn, onePerson)
            assertSourceError(SourceError.SERVICE_CHANGED) { signIn(fake) }
            assertEquals(1, fake.requests.size)
        }
    }

    @Test fun `yönlendirme döngüye girmez`() {
        val fake = Fake(*Array(9) { redirect("eu") })
        assertSourceError(SourceError.SERVICE_CHANGED) { signIn(fake) }
        assertEquals(3, fake.requests.size)
    }

    @Test fun `giriş hataları`() {
        listOf(
            """{"status":2,"error":{"message":"notAuthenticated"}}""" to 200 to SourceError.BAD_LOGIN,
            """{"status":429,"data":{"code":60,"data":{"failures":3,"interval":60,"lockout":300},"message":"locked"}}""" to 200 to SourceError.LOCKED,
            "" to 429 to SourceError.LOCKED,
            """{"status":4,"data":{"step":{"type":"tou","componentName":"AcceptDocument"}}}""" to 200 to SourceError.ACTION_NEEDED,
            """{"status":920,"data":{"minimumVersion":"9.0.0"}}""" to 403 to SourceError.SERVICE_CHANGED,
            """{"status":0,"data":{}}""" to 200 to SourceError.SERVICE_CHANGED,
            "<html>" to 200 to SourceError.SERVICE_CHANGED,
        ).forEach { (reply, expected) ->
            val fake = Fake(reply, loggedIn)
            assertSourceError(expected) { signIn(fake) }
            assertEquals(1, fake.requests.size)
        }
        assertSourceError(SourceError.NO_PERSON) { signIn(Fake(loggedIn, """{"status":0,"data":[]}""" to 200)) }
    }

    @Test fun `yalnız seçilen kişinin verisi istenir`() {
        val two = """{"status":0,"data":[{"patientId":"$ADA","firstName":"Ada"},{"patientId":"$DENIZ","firstName":"Deniz"}]}"""
        val people = signIn(Fake(loggedIn, two to 200))
        assertEquals(listOf("Ada", "Deniz"), people.map { it.person })

        val now = Instant.now()
        val reply = """{"status":0,"data":{"connection":{"glucoseMeasurement":${item(stamp(now), 110, ""","TrendArrow":3""")}},
            "graphData":[${item(stamp(now.minusSeconds(7200)), 90)}]}}""" to 200
        val fake = Fake(reply, reply)
        val source = LibreLinkUpClient(people[1], fake)
        assertEquals(listOf(90, 110), source.readings(1440).map { it.mgdl })
        assertEquals(listOf(110), source.readings(60).map { it.mgdl })
        assertTrue(fake.requests.all { it.url == "https://api-eu.libreview.io/llu/connections/$DENIZ/graph" })
        assertEquals("Bearer anahtar", fake.requests[0].headers["Authorization"])
        assertEquals(ABC_HASH, fake.requests[0].headers["Account-Id"])
    }

    @Test fun `okuma hataları`() {
        val login = signIn(Fake(loggedIn, onePerson)).single()
        listOf(401 to SourceError.SESSION_ENDED, 429 to SourceError.SERVICE_CHANGED, 403 to SourceError.SERVICE_CHANGED).forEach { (http, expected) ->
            assertSourceError(expected) { LibreLinkUpClient(login, Fake("{}" to http)).readings(60) }
        }
        assertTrue(SourceError.SESSION_ENDED.needsSignIn)
        assertFalse(SourceError.SERVICE_CHANGED.needsSignIn)
    }

    @Test fun `ölçümler`() {
        val readings = parse(
            item("12/23/2025 2:00:00 PM", 145, ""","TrendArrow":1"""),
            item("12/23/2025 2:00:00 PM", 145), item("12/23/2025 12:05:00 PM", 40, ""","isLow":true"""),
            item("12/23/2025 12:05:00 AM", 400, ""","isHigh":true"""), item("12/23/2025 01:00:00 PM", 60, ""","isLow":true"""),
        )
        // Aynı ölçüm iki kez gelirse yönü olan kalır. Saat UTC'dir; telefonun saati kullanılmaz.
        assertEquals(listOf(401, 39, 60, 145), readings.map { it.mgdl })
        assertEquals(listOf(null, null, null, Trend.DOWN), readings.map { it.trend })
        assertEquals(Instant.ofEpochSecond(1_766_498_400), readings[3].time)
        assertEquals(Instant.ofEpochSecond(1_766_448_300), readings[0].time)

        val arrows = (0..6).map { parse(item("12/23/2025 2:00:00 PM", 100, ""","TrendArrow":$it""")).single().trend }
        assertEquals(listOf(null, Trend.DOWN, Trend.SLIGHT_DOWN, Trend.FLAT, Trend.SLIGHT_UP, Trend.UP, null), arrows)
        assertEquals(emptyList(), parse("null"))
        assertSourceError(SourceError.SERVICE_CHANGED) { parse(item("2025-12-23T14:00:00Z", 100)) }
        assertSourceError(SourceError.SERVICE_CHANGED) { parse(item("12/23/2025 2:00:00 PM", 0)) }
    }
}
