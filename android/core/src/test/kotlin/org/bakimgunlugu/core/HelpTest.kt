package org.bakimgunlugu.core

import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HelpTest {
    @AfterTest fun turkish() = Language.use("tr")

    @Test fun `acil numara internetsiz bilinir, listede olmayan ülkeye numara uydurulmaz`() {
        assertEquals("112", EmergencyNumbers.of("TR"))
        assertEquals("911", EmergencyNumbers.of("US"))
        assertNull(EmergencyNumbers.of("XX"))
    }

    @Test fun `ülkeler Türkiye başta, seçilen dilin alfabesiyle sıralanır`() {
        val turkish = EmergencyNumbers.countries().map(::countryName)
        assertEquals("Türkiye", turkish.first())
        assertTrue(turkish.indexOf("Çad") < turkish.indexOf("Danimarka"))
        Language.use("en")
        assertEquals("Germany", countryName("DE"))
    }

    @Test fun `uzaklık yaklaşık yazılır`() {
        assertEquals("yaklaşık 100 m", formatDistance(20))
        assertEquals("yaklaşık 800 m", formatDistance(840))
        assertEquals("yaklaşık 1,2 km", formatDistance(1234))
    }

    @Test fun `konum yüz metreye yuvarlanır`() {
        val here = Position.rounded(39.123456, -32.98765)
        assertEquals(39.123, here.latitude)
        assertEquals(-32.988, here.longitude)
    }

    @Test fun `sunucunun yanıtı okunur, yazmayan bilgi varsayılmaz`() {
        val hospitals = parsePlaces(File("../../contract/expected/places-hospital.json").readText())
        assertTrue(hospitals.test)
        assertFalse(hospitals.onDuty)
        assertEquals("Acil servisi olup olmadığı yazmıyor", hospitals.places.first().copy(emergency = null).emergencyNote)
        assertEquals("yaklaşık 100 m", Place(latitude = 1.0, longitude = 2.0, distanceM = 90).about)
    }
}
