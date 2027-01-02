package org.bakimgunlugu.app

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.pm.PackageManager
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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.roundToInt
import androidx.lifecycle.viewmodel.compose.viewModel
import org.bakimgunlugu.core.AmountUnit
import org.bakimgunlugu.core.Food
import org.bakimgunlugu.core.FoodPick
import org.bakimgunlugu.core.PhotoService
import org.bakimgunlugu.core.eatenIn
import org.bakimgunlugu.core.groups
import org.bakimgunlugu.core.put
import org.bakimgunlugu.core.range
import org.bakimgunlugu.core.search
import org.bakimgunlugu.core.staples
import org.bakimgunlugu.core.total
import org.bakimgunlugu.core.tr

/** Fotoğraftan veya listeden karbonhidrat tahmini. Kayıt eklemez; sonucu forma yazar. */
@Composable
internal fun MealScreen(model: DayViewModel, meal: MealEstimate, modifier: Modifier) {
    meal.label?.let {
        LabelScreen(model, it, modifier)
        return
    }
    val enabled = !model.busy
    val sum = meal.picks.total(meal.table)
    var query by rememberSaveable { mutableStateOf("") }
    // Açık başlık ve miktarı seçilen yiyecek; ikincisi öğündeyse sırasıyla, değilse null ile birliktedir.
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<Pair<Int?, FoodPick>?>(null) }
    var cooking by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        meal.asked?.let {
            editing = null to it
            model.changeMeal(meal.copy(asked = null))
        }
    }
    fun put(pick: FoodPick) {
        model.changeMeal(meal.copy(picks = meal.picks.put(pick)))
        query = ""
    }
    editing?.let { (index, pick) ->
        FoodEditor(pick, meal, index != null, modifier, { editing = null }) { next ->
            if (index == null) put(next) else model.changeMeal(meal.copy(picks = meal.picks.mapIndexed { i, old -> if (i == index) next else old }))
            editing = null
        }
        return
    }
    if (cooking) {
        RecipeScreen(viewModel(key = "mealRecipes") { RecipeViewModel(model) }, modifier, { cooking = false }) {
            editing = null to FoodPick.of(it)
            cooking = false
        }
        return
    }
    val choose = { food: Food -> editing = null to FoodPick.of(food) }
    // İlk porsiyonu hemen ekler; porsiyonu olmayan besinin miktarı sorulur.
    val add = { food: Food -> FoodPick.of(food).let { if (it.estimate(meal.table) == null) choose(food) else put(it) } }
    BackHandler(onBack = model::closeMeal)
    FormPage(modifier, tr("Karbonhidrat tahmini"), enabled, model::closeMeal, actions = {
        if (query.isNotBlank()) return@FormPage
        Problem(model.message)
        sum?.let { Text(tr("≈ {0} g, {1} g arası olabilir", it.carbs.roundToInt(), it.range), style = Type.title) }
        MainButton(tr("Tahmini forma yaz"), enabled && sum != null, model::useMeal)
    }, scroll = key(query.isBlank()) { rememberScrollState() }, pinned = {
        // Arama kutusu hep görünür; klavye açıkken altında yalnız sonuçlar kalır.
        Box(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) { Field(tr("Listeden yiyecek ekle"), query, enabled, KeyboardType.Text, hint = tr("Örneğin pilav")) { query = it } }
    }) {
        if (query.isNotBlank()) {
            val found = meal.table.search(query)
            if (found.isEmpty()) {
                Small(tr("Listede yok. Karbonhidratı paketinden veya bir besin tablosundan forma yazabilirsiniz."))
                SecondButton(tr("Paketli besinin etiketini oku"), enabled, model::openLabel)
            } else Panel(padding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)) { found.forEach { ListedFood(it, enabled, choose, add) } }
            return@FormPage
        }
        if (meal.table.photo != PhotoService.NONE) PhotoButtons(model, meal, enabled)
        if (meal.picks.any { it.test }) Notice {
            NoticeText(tr("Test verisi."), strong = true)
            NoticeText(tr("Fotoğraf sonucu uydurmadır, fotoğrafınıza bakılmadı. Bu sayıyla insülin yapmayın."))
        }
        if (meal.picks.isNotEmpty()) FoodCard(tr("Öğündekiler")) {
            meal.picks.forEachIndexed { index, pick ->
                val carbs = pick.estimate(meal.table)?.let { tr("{0} g karbonhidrat ({1} g)", it.carbs.roundToInt(), it.range) } ?: tr("Miktarı sayı olarak yazın.")
                FoodRow(pick.name, "${pick.summary}\n$carbs", tr("{0}: miktarı değiştir", pick.name), enabled, { editing = index to pick }) {
                    SquareButton(Icons.close, tr("{0}: çıkar", pick.name), enabled) { model.changeMeal(meal.copy(picks = meal.picks.filterIndexed { i, _ -> i != index })) }
                }
            }
        }
        SecondButton(tr("Paketli besinin etiketini oku"), enabled, model::openLabel)
        SecondButton(tr("Tariflerden seç"), enabled) { cooking = true }
        val eaten = meal.table.eatenIn(model.frequent)
        if (eaten.isNotEmpty()) FoodCard(tr("Sık yenenler")) { eaten.forEach { ListedFood(it, enabled, choose, add) } }
        if (meal.table.own.isNotEmpty()) OwnFoods(model, meal, enabled, choose, add)
        val staples = meal.table.staples(eaten)
        if (staples.isNotEmpty()) FoodCard(tr("Temel yiyecekler")) { staples.forEach { ListedFood(it, enabled, choose, add) } }
        FoodCard(tr("Bütün yiyecekler")) {
            meal.table.groups.forEach { group ->
                val open = group == opened
                Row(Modifier.fillMaxWidth().clickable(enabled, role = Role.Button) { opened = if (open) null else group }
                    .semantics { stateDescription = if (open) tr("Açık") else tr("Kapalı") }.heightIn(min = 52.dp), gap, Alignment.CenterVertically) {
                    Text(group, Modifier.weight(1f), style = Type.bodyStrong)
                    Icon(Icons.forward, null, Modifier.size(20.dp).rotate(if (open) -90f else 90f), Tint.muted)
                }
                if (open) meal.table.foods.filter { it.group == group }.forEach { ListedFood(it, enabled, choose, add) }
            }
        }
        if (meal.picks.isNotEmpty()) {
            Small(tr("Yağ, sos ve tarif farkı fotoğrafta görünmez. Mutfak terazisiyle tartmak aralığı en çok daraltan adımdır. Buradan insülin dozu hesaplanmaz."))
        }
    }
}

@Composable
private fun PhotoButtons(model: DayViewModel, meal: MealEstimate, enabled: Boolean) {
    PhotoSource(if (enabled) tr("Fotoğraf çek") else tr("Fotoğraf inceleniyor…"), enabled, { context, uri -> smallJpeg(context, uri) }, model::readPhoto)
    Small(tr("{0} Tabağın tamamını, yanında çatal veya kaşıkla çekin.", (if (meal.table.photo == PhotoService.TEST) tr("Fotoğraf tanıma servisi henüz bağlı değil; fotoğrafa bakılmaz, uydurma test sonucu gelir.")
        else tr("Fotoğraf incelenmek için Anthropic'in Claude servisine gönderilir; günlükte saklanmaz."))))
    val picture = remember(meal.photo) { meal.photo?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }?.asImageBitmap() }
    if (picture != null) Image(picture, tr("Seçilen öğün fotoğrafı"), Modifier.fillMaxWidth().heightIn(max = 220.dp).clip(CardShape), contentScale = ContentScale.Crop)
}

/**
 * Kamera uygulamasını açmadan önce kamera iznini ister. Uygulama görüntülü görüşme için bu izni bildirdiğinden, izin yokken
 * Android başka kamera uygulamasını da açtırmaz. [onResult] izin verilmediyse false alır.
 */
@Composable
internal fun rememberCameraPermission(onResult: (Boolean) -> Unit): () -> Unit {
    val context = LocalContext.current
    val latest by rememberUpdatedState(onResult)
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { latest(it) }
    return {
        if (context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) latest(true)
        else permission.launch(Manifest.permission.CAMERA)
    }
}

internal val CAMERA_REFUSED get() = tr("Kamera izni verilmedi. İzni telefonun ayarlarından açabilir veya galeriden seçebilirsiniz.")

/** Kamera veya galeri. [open] arka planda çalışır; kameranın geçici dosyası okununca silinir. */
@Composable
internal fun <T> PhotoSource(label: String, enabled: Boolean, open: (Context, Uri) -> T?, onPhoto: (() -> T?) -> Unit) {
    val context = LocalContext.current
    var problem by remember { mutableStateOf<String?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val file = photoFile(context)
        if (taken) onPhoto { try { open(context, Uri.fromFile(file)) } finally { file.delete() } } else file.delete()
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) onPhoto { open(context, uri) }
    }
    val shoot = rememberCameraPermission { given ->
        val file = photoFile(context).apply { parentFile!!.mkdirs() }
        problem = if (!given) CAMERA_REFUSED else try {
            camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.photo", file))
            null
        } catch (_: ActivityNotFoundException) {
            tr("Bu telefonda kamera uygulaması bulunamadı. Galeriden seçebilirsiniz.")
        }
    }
    MainButton(label, enabled, shoot)
    Problem(problem)
    SecondButton(tr("Galeriden seç"), enabled) { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
}

@Composable
private fun FoodCard(title: String, rows: @Composable ColumnScope.() -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Heading(title, style = Type.section)
    Panel(padding = PaddingValues(horizontal = 16.dp, vertical = 6.dp), content = rows)
}

/** Dokununca [onOpen]; sağındaki [button] ayrı bir düğmedir. */
@Composable
private fun FoodRow(name: String, detail: String, label: String, enabled: Boolean, onOpen: () -> Unit, button: @Composable () -> Unit) =
    Row(Modifier.fillMaxWidth(), gap, Alignment.CenterVertically) {
        Column(Modifier.weight(1f).clickable(enabled, label, Role.Button, onClick = onOpen).heightIn(min = 60.dp).padding(vertical = 8.dp), Arrangement.Center) {
            Text(name, style = Type.bodyStrong)
            Small(detail)
        }
        button()
    }

@Composable
private fun ListedFood(food: Food, enabled: Boolean, choose: (Food) -> Unit, add: (Food) -> Unit) =
    FoodRow(food.name, food.hint, tr("{0}: miktar seç", food.name), enabled, { choose(food) }) {
        SquareButton(Icons.plus, tr("{0}: ekle", food.name), enabled) { add(food) }
    }

/** Kişinin etiketten kaydettikleri. */
@Composable
private fun OwnFoods(model: DayViewModel, meal: MealEstimate, enabled: Boolean, choose: (Food) -> Unit, add: (Food) -> Unit) {
    var removing by remember { mutableStateOf<Food?>(null) }
    FoodCard(tr("Besinlerim")) {
        meal.table.own.forEach { food ->
            FoodRow(food.name, food.hint, tr("{0}: miktar seç", food.name), enabled, { choose(food) }) {
                SquareButton(Icons.close, tr("{0}: listeden sil", food.name), enabled) { removing = food }
                SquareButton(Icons.plus, tr("{0}: ekle", food.name), enabled) { add(food) }
            }
        }
    }
    removing?.let { food ->
        Confirm(tr("{0} silinsin mi?", food.name), tr("Besinlerinizden silinir. Eklenmiş öğünler değişmez."), { removing = null }) { model.deleteFood(food) }
    }
}

/** Bir yiyeceğin porsiyonunu ve miktarını seçtirir; onaylanınca öğüne girer. */
@Composable
private fun FoodEditor(start: FoodPick, meal: MealEstimate, editing: Boolean, modifier: Modifier, onClose: () -> Unit, onSave: (FoodPick) -> Unit) {
    var pick by remember { mutableStateOf(start) }
    val estimate = pick.estimate(meal.table)
    BackHandler(onBack = onClose)
    FormPage(modifier, pick.name, true, onClose, actions = {
        // Klavye açıkken de görünsün diye sonuç düğmenin hemen üstündedir.
        if (estimate == null) Small(tr("Miktarı sayı olarak yazın.")) else Text(tr("{0} g karbonhidrat", estimate.carbs.roundToInt()), style = Type.title)
        MainButton(if (editing) tr("Miktarı değiştir") else tr("Öğüne ekle"), estimate != null) { onSave(pick) }
    }) {
        Row(Modifier.fillMaxWidth(), gap, Alignment.Bottom) {
            val less = pick.stepped(false)
            SquareButton(Icons.minus, tr("Azalt"), less != null) { less?.let { pick = it } }
            Box(Modifier.weight(1f)) { Field(tr("Miktar: {0}", pick.label(pick.unit)), pick.amount, true, KeyboardType.Decimal) { pick = pick.copy(amount = it) } }
            SquareButton(Icons.plus, tr("Artır")) { pick.stepped(true)?.let { pick = it } }
        }
        Panel(Modifier.selectableGroup(), PaddingValues(horizontal = 16.dp, vertical = 6.dp)) {
            // Fotoğraftan gelen gram tahmini yalnız değiştirilene kadar seçenektir.
            (listOfNotNull(AmountUnit.Photo.takeIf { pick.unit == it }) + pick.units).forEach { unit ->
                val on = unit == pick.unit
                Row(Modifier.fillMaxWidth().selectable(on, role = Role.RadioButton) { if (!on) pick = pick.with(unit) }.heightIn(min = 52.dp), gap, Alignment.CenterVertically) {
                    RadioButton(on, null)
                    Text(pick.label(unit), style = Type.bodyStrong)
                }
            }
        }
        estimate?.let {
            Small(if (pick.recipe) tr("{0} g arası olabilir. Malzemeleri tartmak ve yemeği eşit porsiyonlara bölmek aralığı daraltır.", it.range)
            else tr("{0} g arası olabilir. Porsiyon gramları yaklaşıktır; tartmak aralığı daraltır.", it.range))
        }
    }
}

private fun photoFile(context: Context) = File(context.cacheDir, "photo/ogun.jpg")

/** Küçültür ve yeniden JPEG yapar; konum gibi fotoğraf bilgileri böylece sunucuya gitmez. Açılamazsa null. */
internal fun smallJpeg(context: Context, uri: Uri, longEdge: Int = 1280): ByteArray? =
    openPhoto(context, uri, longEdge)?.let { ByteArrayOutputStream().apply { it.compress(Bitmap.CompressFormat.JPEG, 85, this) }.toByteArray() }

/** Uzun kenarı en çok [longEdge] olan resim; açılamazsa null. */
internal fun openPhoto(context: Context, uri: Uri, longEdge: Int): Bitmap? = try {
    if (Build.VERSION.SDK_INT >= 28) {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val scale = longEdge.toDouble() / max(info.size.width, info.size.height)
            if (scale < 1) decoder.setTargetSize((info.size.width * scale).roundToInt().coerceAtLeast(1), (info.size.height * scale).roundToInt().coerceAtLeast(1))
        }
    } else {
        // Eski Android fotoğrafı yan gösterebilir; yiyeceği tanımayı etkilemez, etiketi okurken çevrilir.
        fun open() = context.contentResolver.openInputStream(uri) ?: throw IOException(tr("Fotoğraf yok"))
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, size) }
        val options = BitmapFactory.Options().apply { inSampleSize = max(1, max(size.outWidth, size.outHeight) / longEdge) }
        open().use { BitmapFactory.decodeStream(it, null, options) }
    }
} catch (_: IOException) {
    null
} catch (_: SecurityException) {
    null
}
