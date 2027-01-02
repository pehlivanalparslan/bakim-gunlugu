package org.bakimgunlugu.app

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryProblem
import org.bakimgunlugu.core.Language
import org.bakimgunlugu.core.Recipe
import org.bakimgunlugu.core.RecipeFilter
import org.bakimgunlugu.core.RecipeMeal
import org.bakimgunlugu.core.of
import org.bakimgunlugu.core.range
import org.bakimgunlugu.core.suggestion
import org.bakimgunlugu.core.tr

/** Tarifler bütün günlüklerde aynıdır; kişiyle ilgili bilgi içermez. */
class RecipeViewModel(val day: DayViewModel) : ViewModel() {
    var opened by mutableStateOf(false)
        private set
    private var loaded by mutableStateOf<Pair<String, List<Recipe>>?>(null)
    /** Metinler sunucudan seçili dilde gelir; dil değişince eskisi gösterilmez. */
    val recipes get() = loaded?.takeIf { it.first == Language.code }?.second
    var failure by mutableStateOf<String?>(null)
        private set
    private var job: Job? = null

    fun open() { opened = true }
    fun leave() { opened = false }

    fun load() {
        if (recipes != null) return
        job?.cancel()
        val language = Language.code
        failure = null
        job = viewModelScope.launch {
            try {
                loaded = language to day.request { it.recipes() }
            } catch (e: DiaryException) {
                if (e.problem == DiaryProblem.OTHER) failure = e.message
            }
        }
    }
}

/** Bakım sekmesindeki giriş kartı. */
@Composable
internal fun RecipesCard(model: RecipeViewModel) = LinkCard(tr("Tarifler"), tr("Tip 1 diyabete uygun, porsiyon karbonhidratı hesaplanmış tarifler"), model::open)

/** Öğünlere göre tarifler ve seçilen tarifin sayfası. Kayıt eklemez. [onAdd] yoksa kişi öğün ekleyemez ve düğme görünmez. */
@Composable
internal fun RecipeScreen(model: RecipeViewModel, modifier: Modifier, onClose: () -> Unit, onAdd: ((Recipe) -> Unit)?) {
    LaunchedEffect(Language.code) { model.load() }
    // Tariften dönünce liste kaldığı yerde durur.
    val scroll = rememberScrollState()
    var shown by rememberSaveable { mutableStateOf<String?>(null) }
    var filter by rememberSaveable { mutableStateOf<RecipeFilter?>(null) }
    var whole by rememberSaveable { mutableStateOf<RecipeMeal?>(null) }
    val recipes = model.recipes
    recipes?.find { it.id == shown }?.let {
        RecipePage(it, modifier, { shown = null }, onAdd)
        return
    }
    BackHandler(onBack = onClose)
    Column(modifier.verticalScroll(scroll)) {
        TopBar(tr("Tarifler"), onClose = onClose)
        Column(Modifier.padding(bottom = 24.dp), Arrangement.spacedBy(18.dp)) {
            model.failure?.let {
                Column(edge, gap) {
                    Notice {
                        NoticeText(tr("Tarifler alınamadı."), strong = true)
                        NoticeText(it)
                    }
                    SecondButton(tr("Yeniden dene"), onClick = model::load)
                }
            }
            if (recipes == null) {
                if (model.failure == null) Text(tr("Yükleniyor…"), Modifier.padding(20.dp), color = Tint.muted)
                return@Column
            }
            val open = { recipe: Recipe -> shown = recipe.id }
            if (filter == null) recipes.suggestion(model.day.now())?.let {
                Column(edge, gap) {
                    Heading(tr("Sıradaki öğün için: {0}", it.meal.title), style = Type.section)
                    Tile(it, 190.dp, Modifier.fillMaxWidth(), open)
                }
            }
            Column(edge, gap) {
                Chips(RecipeFilter.entries, { it == filter }, { it.title }, true) { filter = if (it == filter) null else it }
                if (filter == RecipeFilter.NO_GLUTEN) Small(tr("Paketli ürünlere gluten bulaşmış olabilir; etiketini yine kontrol edin."))
            }
            RecipeMeal.entries.forEach { meal ->
                val found = recipes.of(meal, filter)
                if (found.isNotEmpty()) MealRow(meal, found, whole == meal, { whole = if (whole == meal) null else meal }, open)
            }
            Small(tr("Karbonhidrat, malzemelerin gramından hesaplanır; lif hariçtir. Tarifler tedavi önerisi değildir."), edge)
        }
    }
}

private val edge = Modifier.padding(horizontal = 20.dp)

@Composable
private fun MealRow(meal: RecipeMeal, recipes: List<Recipe>, whole: Boolean, onWhole: () -> Unit, open: (Recipe) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    TitleRow(edge) {
        Heading(meal.title, style = Type.section)
        if (recipes.size > 2) {
            val label = if (whole) tr("Daha az göster") else tr("Tümünü gör ({0})", recipes.size)
            TextButton(onWhole, Modifier.semantics { contentDescription = "${meal.title}, $label" }) { Text(label, style = Type.label) }
        }
    }
    if (whole) Column(edge, gap) { recipes.forEach { Tile(it, 170.dp, Modifier.fillMaxWidth(), open) } }
    else LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = gap) { items(recipes, { it.id }) { Tile(it, 140.dp, Modifier.width(236.dp), open) } }
}

/** Listedeki kart. En büyük sayı bir porsiyonun karbonhidratıdır. */
@Composable
private fun Tile(recipe: Recipe, height: Dp, modifier: Modifier, open: (Recipe) -> Unit) =
    Column(modifier.clip(CardShape).background(Tint.surface).outlined(CardShape).clickable(role = Role.Button) { open(recipe) }) {
        Picture(recipe, height)
        Column(Modifier.padding(14.dp), Arrangement.spacedBy(3.dp)) {
            Text(recipe.name, style = Type.bodyStrong)
            Text(tr("{0} g karbonhidrat", recipe.carbs.carbs.roundToInt()), color = Tint.meal, style = Type.section)
            Small(tr("{0} dk · {1} kcal", recipe.minutes, recipe.perServing.kcal.roundToInt()))
        }
    }

/** Çizimin zemini saydamdır; rengini seçili görünüm verir. */
@Composable
private fun Picture(recipe: Recipe, height: Dp, modifier: Modifier = Modifier) {
    val assets = LocalContext.current.assets
    val image by produceState<ImageBitmap?>(null, recipe.id) {
        value = withContext(Dispatchers.IO) { assets.open(recipe.picture).use(BitmapFactory::decodeStream)?.asImageBitmap() }
    }
    val ground = when (recipe.meal) {
        RecipeMeal.BREAKFAST -> Tint.mealSoft
        RecipeMeal.LUNCH -> Tint.accentSoft
        RecipeMeal.DINNER -> Tint.glucoseBand
        RecipeMeal.SNACK -> Tint.insulinSoft
    }
    Box(modifier.fillMaxWidth().height(height).background(ground), Alignment.Center) {
        image?.let { Image(it, null, Modifier.fillMaxSize().padding(vertical = 6.dp), contentScale = ContentScale.Fit) }
    }
}

@Composable
private fun RecipePage(recipe: Recipe, modifier: Modifier, onBack: () -> Unit, onAdd: ((Recipe) -> Unit)?) {
    var nutrition by rememberSaveable { mutableStateOf(false) }
    var servings by rememberSaveable { mutableIntStateOf(recipe.servings) }
    BackHandler(onBack = onBack)
    Column(modifier.fillMaxSize()) {
        TopBar(recipe.name, label = tr("Tariflere dön"), onClose = onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = 4.dp, bottom = 20.dp), Arrangement.spacedBy(16.dp)) {
            Picture(recipe, 240.dp, Modifier.clip(CardShape))
            Text(recipe.about)
            Panel(Modifier.semantics(mergeDescendants = true) {}) {
                Text(tr("{0} g", recipe.carbs.carbs.roundToInt()), color = Tint.meal, style = Type.total)
                Text(recipe.serving?.let { tr("karbonhidrat, 1 porsiyonda ({0})", it) } ?: tr("karbonhidrat, 1 porsiyonda"), style = Type.bodyStrong)
                Small(tr("{0} g arası olabilir. Malzemeleri tartmak ve yemeği eşit porsiyonlara bölmek aralığı daraltır.", recipe.carbs.range))
            }
            val facts = listOf(
                tr("Hazırlama") to tr("{0} dakika", recipe.prepMinutes),
                tr("Pişirme") to if (recipe.cookMinutes == 0) tr("Pişmez") else tr("{0} dakika", recipe.cookMinutes),
                tr("Zorluk") to recipe.difficulty,
                tr("Enerji") to tr("{0} kcal", recipe.perServing.kcal.roundToInt()),
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                facts.chunked(if (largeText()) 1 else 2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { row.forEach { (name, value) -> Fact(name, value, Modifier.weight(1f)) } }
                }
            }
            Choice(listOf(false, true), nutrition, { if (it) tr("Besin değerleri") else tr("Tarif") }) { nutrition = it }
            if (nutrition) Values(recipe) else Method(recipe, servings) { servings = it }
        }
        onAdd?.let { Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 16.dp)) { MainButton(tr("Öğüne ekle")) { it(recipe) } } }
    }
}

@Composable
private fun Fact(name: String, value: String, modifier: Modifier) =
    Column(modifier.clip(ControlShape).background(Tint.surface).outlined(ControlShape).padding(12.dp).semantics(mergeDescendants = true) {}) {
        Small(name)
        Text(value, style = Type.section)
    }

@Composable
private fun Method(recipe: Recipe, servings: Int, onServings: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Heading(tr("Malzemeler"), style = Type.section)
        Row(horizontalArrangement = gap, verticalAlignment = Alignment.CenterVertically) {
            Text(tr("{0} porsiyon", servings), Modifier.weight(1f), style = Type.section)
            SquareButton(Icons.minus, tr("Porsiyonu azalt"), servings > 1) { onServings(servings - 1) }
            SquareButton(Icons.plus, tr("Porsiyonu artır"), servings < 12) { onServings(servings + 1) }
        }
        Small(tr("Porsiyon sayısı malzemeleri değiştirir; bir porsiyonun karbonhidratı aynı kalır."))
        Panel(padding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)) {
            recipe.ingredients.forEachIndexed { index, it ->
                if (index > 0) HorizontalDivider(color = Tint.line)
                TitleRow(Modifier.padding(vertical = 10.dp).semantics(mergeDescendants = true) {}) {
                    Column(Modifier.widthIn(max = 190.dp).padding(end = 12.dp)) {
                        Text(it.name, style = Type.bodyStrong)
                        Small(recipe.carbs(it, servings))
                    }
                    Text(recipe.amount(it, servings), textAlign = TextAlign.End)
                }
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Heading(tr("Yapılışı"), style = Type.section)
        Panel {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                recipe.steps.forEachIndexed { index, step ->
                    Row(Modifier.semantics(mergeDescendants = true) {}, gap) {
                        Text("${index + 1}", Modifier.widthIn(min = 20.dp), Tint.accent, style = Type.section)
                        Text(step)
                    }
                }
            }
        }
    }
}

@Composable
private fun Values(recipe: Recipe) {
    val one = recipe.perServing
    fun grams(value: Double) = tr("{0} g", value.roundToInt())
    Heading(tr("1 porsiyonda"), style = Type.section)
    Panel(padding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)) {
        listOf(
            tr("Karbonhidrat (lif hariç)") to grams(one.carbs), tr("Lif") to grams(one.fiber), tr("Protein") to grams(one.protein), tr("Yağ") to grams(one.fat),
            tr("Enerji") to tr("{0} kcal", one.kcal.roundToInt()),
        ).forEachIndexed { index, (name, value) ->
            if (index > 0) HorizontalDivider(color = Tint.line)
            TitleRow(Modifier.padding(vertical = 12.dp).semantics(mergeDescendants = true) {}) {
                Text(name)
                Text(value, style = Type.bodyStrong)
            }
        }
    }
    recipe.allergens?.let {
        Panel {
            Text(tr("İçinde var: {0}", it), style = Type.bodyStrong)
            Small(tr("Alerjiniz varsa paketli ürünlerin etiketini de kontrol edin."))
        }
    }
    Notice { NoticeText(tr("Yağı veya proteini yüksek öğünler şekeri birkaç saat sonra da yükseltebilir; sonraki saatlerde ölçüme bakın.")) }
    Notice { NoticeText(tr("Tarifler düşük şekeri düzeltmek için uygun değildir. Düşük şekerde hızlı etkili şeker alın.")) }
    Small(tr("Karbonhidrat uygulamanın yiyecek listesinden ve ABD Tarım Bakanlığı'nın FoodData Central verisinden, diğer değerler FoodData Central'dan hesaplanmıştır."))
}
