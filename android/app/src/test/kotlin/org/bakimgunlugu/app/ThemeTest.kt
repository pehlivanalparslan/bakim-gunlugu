package org.bakimgunlugu.app

import java.io.File
import org.bakimgunlugu.core.Design
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Ana ekran bileşeninin ve pencerenin renkleri ortak tasarım dosyasından ayrılmasın. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ThemeTest {
    private val context = RuntimeEnvironment.getApplication()

    private fun check(theme: String) {
        val designs = JSONObject(File("../../design/designs.json").readText()).getJSONObject("designs")
        assertEquals(Design.entries.map { it.key }.toSet(), designs.keys().asSequence().toSet())
        for (design in Design.entries) for (name in listOf("background", "accent", "sky", "onSky", "onSkyMuted")) {
            val resource = "${design.key}_" + name.replace(Regex("[A-Z]")) { "_" + it.value.lowercase() }
            val id = context.resources.getIdentifier(resource, "color", context.packageName)
            assertEquals(resource, designs.getJSONObject(design.key).getJSONObject("color").getJSONObject(name).getString(theme), "#%06X".format(context.getColor(id) and 0xFFFFFF))
        }
    }

    @Test fun `açık renkler`() = check("light")
    @Test @Config(qualifiers = "night") fun `koyu renkler`() = check("dark")

    @Test fun `köşe yarıçapları ortak dosyadaki gibidir`() {
        val designs = JSONObject(File("../../design/designs.json").readText()).getJSONObject("designs")
        for (design in Design.entries) {
            val radius = designs.getJSONObject(design.key).getJSONObject("radius")
            assertEquals(design.key, listOf("card", "button", "control", "icon").map(radius::getInt), listOf(design.card, design.button, design.control, design.icon))
        }
    }

    @Test fun `seçilen tasarım kalır ve rengi değiştirir`() {
        AppDesign.choose(context, Design.UFUK)
        AppDesign.choose(context, Design.KADRAN)
        AppDesign.restore(context)
        assertEquals(Design.KADRAN, AppDesign.current)
        assertNotEquals(AppDesign.color(Design.UFUK, "sky", false, false), AppDesign.color(Design.KADRAN, "sky", false, false))
        AppDesign.choose(context, Design.UFUK)
    }
}
