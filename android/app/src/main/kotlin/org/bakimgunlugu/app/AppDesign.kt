package org.bakimgunlugu.app

import android.content.Context
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import org.bakimgunlugu.core.Design
import org.bakimgunlugu.core.tr
import org.json.JSONObject

/** Kişinin seçtiği görünüm. Yalnız bu telefonda saklanır; sağlık verisi içermez. */
object AppDesign {
    var current by mutableStateOf(Design.UFUK)
        private set

    /** Renk adı: açık, koyu, yüksek karşıtlıkta açık, yüksek karşıtlıkta koyu. */
    private lateinit var colors: Map<Design, Map<String, List<Color>>>
    private lateinit var fonts: Map<Design, Pair<FontFamily, FontFamily>>

    private fun saved(context: Context) = context.getSharedPreferences("design", Context.MODE_PRIVATE)

    fun restore(context: Context) {
        if (!::colors.isInitialized) load(context.applicationContext)
        current = Design.named(saved(context).getString("name", null))
    }

    /** Ekran hemen yeniden çizilir; ana ekran bileşeni de güncellenir. */
    fun choose(context: Context, next: Design) {
        saved(context).edit { putString("name", next.key) }
        current = next
        LiveUpdates.sync(context)
    }

    fun color(design: Design, name: String, dark: Boolean, high: Boolean): Color =
        colors.getValue(design).getValue(name)[(if (high) 2 else 0) + (if (dark) 1 else 0)]

    fun font(design: Design, number: Boolean): FontFamily = fonts.getValue(design).let { if (number) it.second else it.first }

    private fun load(context: Context) {
        val designs = context.assets.open("designs.json").bufferedReader().use { JSONObject(it.readText()) }.getJSONObject("designs")
        colors = Design.entries.associateWith { design ->
            val look = designs.getJSONObject(design.key)
            val (usual, high) = listOf("color", "highContrast").map(look::getJSONObject)
            usual.keys().asSequence().associateWith { name ->
                listOf(usual, high).flatMap { group -> group.getJSONObject(name).let { listOf(it.getString("light"), it.getString("dark")) } }.map { Color(0xFF000000 or it.drop(1).toLong(16)) }
            }
        }
        fun family(name: String) = FontFamily(listOf("Regular" to 400, "SemiBold" to 600, "Bold" to 700).map { (file, weight) -> Font("fonts/$name-$file.ttf", context.assets, FontWeight(weight)) })
        fonts = mapOf(
            Design.UFUK to family("BricolageGrotesque").let { it to it },
            Design.KADRAN to (family("SofiaSans") to FontFamily(listOf(400, 600, 700).map { Font("fonts/SofiaSansExtraCondensed-Bold.ttf", context.assets, FontWeight(it)) })),
            Design.DAMLA to family("Baloo2").let { it to it },
        )
    }
}

/** Görünüm seçimi. Örnekler çizimdir; kişinin verisini göstermez. */
@Composable
internal fun DesignSetting() = Panel {
    val context = LocalContext.current.applicationContext
    Heading(tr("Tasarım"), style = Type.section)
    Small(tr("Yalnız görünüm değişir. Kayıtlarınız, hesaplar ve uyarılar üç tasarımda da aynıdır."), Modifier.padding(top = 2.dp, bottom = 12.dp))
    Row(Modifier.fillMaxWidth().selectableGroup(), Arrangement.spacedBy(8.dp)) {
        Design.entries.forEach { design ->
            val on = design == AppDesign.current
            val shape = RoundedCornerShape(24.dp)
            Column(
                Modifier.weight(1f).clip(shape).border(if (on) 3.dp else 1.dp, if (on) Tint.accent else Tint.line, shape)
                    .selectable(on, role = Role.RadioButton) { if (!on) AppDesign.choose(context, design) }
                    .semantics { contentDescription = "${design.title}. ${design.about}" }.padding(6.dp),
                Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally,
            ) {
                DesignPreview(design, Modifier.fillMaxWidth().height(136.dp))
                Row(Modifier.clearAndSetSemantics {}.padding(bottom = 4.dp), Arrangement.spacedBy(3.dp), Alignment.CenterVertically) {
                    if (on) Icon(Icons.check, null, Modifier.size(16.dp), Tint.accent)
                    Text(design.title, style = Type.bodyStrong, maxLines = 1)
                }
            }
        }
    }
    Text(AppDesign.current.about, Modifier.padding(top = 12.dp).clearAndSetSemantics {})
}
