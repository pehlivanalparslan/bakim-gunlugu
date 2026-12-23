@file:OptIn(ExperimentalLayoutApi::class)

package org.bakimgunlugu.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.roundToInt
import org.bakimgunlugu.core.AmountUnit
import org.bakimgunlugu.core.FoodPick
import org.bakimgunlugu.core.PhotoService
import org.bakimgunlugu.core.formatNumber
import org.bakimgunlugu.core.range
import org.bakimgunlugu.core.search
import org.bakimgunlugu.core.total

/** Fotoğraftan veya listeden karbonhidrat tahmini. Kayıt eklemez; sonucu forma yazar. */
@Composable
internal fun MealScreen(model: DayViewModel, meal: MealEstimate, modifier: Modifier) {
    val enabled = !model.busy
    val sum = meal.picks.total(meal.table)
    var query by rememberSaveable { mutableStateOf("") }
    BackHandler(onBack = model::closeMeal)
    FormPage(modifier, "Karbonhidrat tahmini", enabled, model::closeMeal, actions = {
        Problem(model.message)
        sum?.let { Text("≈ ${it.carbs.roundToInt()} g, ${it.range} g arası olabilir", style = Type.title) }
        MainButton("Tahmini forma yaz", enabled && sum != null, model::useMeal)
    }) {
        if (meal.table.photo != PhotoService.NONE) PhotoButtons(model, meal, enabled)
        if (meal.picks.any { it.test }) Notice {
            NoticeText("Test verisi.", strong = true)
            NoticeText("Fotoğraf sonucu uydurmadır, fotoğrafınıza bakılmadı. Bu sayıyla insülin yapmayın.")
        }
        meal.picks.forEachIndexed { index, pick ->
            PickCard(pick, pick.estimate(meal.table)?.let { "${it.carbs.roundToInt()} g karbonhidrat (${it.range} g)" }, enabled,
                onRemove = { model.changeMeal(meal.copy(picks = meal.picks.filterIndexed { i, _ -> i != index })) },
            ) { next -> model.changeMeal(meal.copy(picks = meal.picks.mapIndexed { i, old -> if (i == index) next else old })) }
        }
        Field("Listeden yiyecek ekle", query, enabled, KeyboardType.Text, hint = "Örneğin pilav") { query = it }
        if (query.isNotBlank()) {
            val found = meal.table.search(query)
            if (found.isEmpty()) Small("Listede yok. Karbonhidratı paketinden veya bir besin tablosundan forma yazabilirsiniz.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                found.forEach { food ->
                    OutlinedButton({
                        model.changeMeal(meal.copy(picks = meal.picks + FoodPick.of(food)))
                        query = ""
                    }, Modifier.heightIn(min = 48.dp), enabled, ControlShape) { Text(food.name, color = Tint.text) }
                }
            }
        }
        if (meal.picks.isNotEmpty()) {
            Small("Yağ, sos ve tarif farkı fotoğrafta görünmez. Mutfak terazisiyle tartmak aralığı en çok daraltan adımdır. Buradan insülin dozu hesaplanmaz.")
        }
    }
}

@Composable
private fun PhotoButtons(model: DayViewModel, meal: MealEstimate, enabled: Boolean) {
    val context = LocalContext.current
    var noCamera by remember { mutableStateOf(false) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val file = photoFile(context)
        if (taken) model.readPhoto { try { smallJpeg(context, Uri.fromFile(file)) } finally { file.delete() } } else file.delete()
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) model.readPhoto { smallJpeg(context, uri) }
    }
    MainButton(if (enabled) "Fotoğraf çek" else "Fotoğraf inceleniyor…", enabled) {
        val file = photoFile(context).apply { parentFile!!.mkdirs() }
        try {
            camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.photo", file))
        } catch (_: ActivityNotFoundException) {
            noCamera = true
        }
    }
    if (noCamera) Problem("Bu telefonda kamera uygulaması bulunamadı. Galeriden seçebilirsiniz.")
    SecondButton("Galeriden seç", enabled) { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    Small((if (meal.table.photo == PhotoService.TEST) "Fotoğraf tanıma servisi henüz bağlı değil; fotoğrafa bakılmaz, uydurma test sonucu gelir."
        else "Fotoğraf incelenmek için Anthropic'in Claude servisine gönderilir; günlükte saklanmaz.") +
        " Tabağın tamamını, yanında çatal veya kaşıkla çekin.")
    val picture = remember(meal.photo) { meal.photo?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }?.asImageBitmap() }
    if (picture != null) Image(picture, "Seçilen öğün fotoğrafı", Modifier.fillMaxWidth().heightIn(max = 220.dp).clip(CardShape), contentScale = ContentScale.Crop)
}

@Composable
private fun PickCard(pick: FoodPick, result: String?, enabled: Boolean, onRemove: () -> Unit, onChange: (FoodPick) -> Unit) = Panel {
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(pick.name, Modifier.weight(1f), style = Type.section)
        SquareButton(Icons.close, "${pick.name}: çıkar", enabled, onRemove)
    }
    Row(Modifier.padding(vertical = 10.dp), gap) {
        Box(Modifier.weight(1f)) { Field("Miktar", pick.amount, enabled, KeyboardType.Decimal) { onChange(pick.copy(amount = it)) } }
        Box(Modifier.weight(2f)) {
            var open by remember { mutableStateOf(false) }
            PickField("Birim", pick.unit.label, enabled, Modifier.fillMaxWidth()) { open = true }
            DropdownMenu(open, { open = false }) {
                (pick.portions.map(AmountUnit::Of) + AmountUnit.Weighed).forEach { unit ->
                    DropdownMenuItem({ Text(unit.label) }, onClick = {
                        open = false
                        onChange(pick.with(unit))
                    })
                }
            }
        }
    }
    Small(result ?: "Miktarı sayı olarak yazın.")
}

private val AmountUnit.label get() = when (this) {
    AmountUnit.Photo -> "gram, tahmin"
    AmountUnit.Weighed -> "gram, tartıldı"
    is AmountUnit.Of -> "${portion.label} (${formatNumber(portion.grams)} g)"
}

private fun photoFile(context: Context) = File(context.cacheDir, "photo/ogun.jpg")

private const val LONG_EDGE = 1280

/** Küçültür ve yeniden JPEG yapar; konum gibi fotoğraf bilgileri böylece sunucuya gitmez. Açılamazsa null. */
private fun smallJpeg(context: Context, uri: Uri): ByteArray? = try {
    val image = if (Build.VERSION.SDK_INT >= 28) {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val scale = LONG_EDGE.toDouble() / max(info.size.width, info.size.height)
            if (scale < 1) decoder.setTargetSize((info.size.width * scale).roundToInt().coerceAtLeast(1), (info.size.height * scale).roundToInt().coerceAtLeast(1))
        }
    } else {
        // Eski Android fotoğrafı yan gösterebilir; yiyeceği tanımayı etkilemez.
        fun open() = context.contentResolver.openInputStream(uri) ?: throw IOException("Fotoğraf yok")
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, size) }
        val options = BitmapFactory.Options().apply { inSampleSize = max(1, max(size.outWidth, size.outHeight) / LONG_EDGE) }
        open().use { BitmapFactory.decodeStream(it, null, options) }
    }
    image?.let { ByteArrayOutputStream().apply { it.compress(Bitmap.CompressFormat.JPEG, 85, this) }.toByteArray() }
} catch (_: IOException) {
    null
} catch (_: SecurityException) {
    null
}
