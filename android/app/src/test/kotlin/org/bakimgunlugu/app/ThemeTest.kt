package org.bakimgunlugu.app

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Uygulamanın renkleri ortak tasarım dosyasından ayrılmasın. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ThemeTest {
    private fun check(theme: String, group: String = "color", suffix: String = "") {
        val context = RuntimeEnvironment.getApplication()
        val tokens = JSONObject(File("../../design/tokens.json").readText()).getJSONObject(group)
        val names = tokens.keys().asSequence().associateWith { name -> name.replace(Regex("[A-Z]")) { "_" + it.value.lowercase() } }
        fun all(value: (String, String) -> String) = names.map { (token, resource) -> "$token ${value(token, resource)}" }
        assertEquals(
            all { token, _ -> tokens.getJSONObject(token).getString(theme) },
            all { _, resource ->
                val id = context.resources.getIdentifier(resource + suffix, "color", context.packageName)
                if (id == 0) "yok" else "#%06X".format(context.getColor(id) and 0xFFFFFF)
            },
        )
    }

    @Test fun `açık renkler`() = check("light")
    @Test @Config(qualifiers = "night") fun `koyu renkler`() = check("dark")
    @Test fun `yüksek karşıtlık, açık`() = check("light", "highContrast", "_high")
    @Test @Config(qualifiers = "night") fun `yüksek karşıtlık, koyu`() = check("dark", "highContrast", "_high")
}
