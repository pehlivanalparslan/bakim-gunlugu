import BakimCore
import SwiftUI

/// Bakım sekmesindeki giriş kartı.
struct RecipesCard: View {
    let model: RecipeModel

    var body: some View {
        LinkCard(title: tr("Tarifler"), note: tr("Tip 1 diyabete uygun, porsiyon karbonhidratı hesaplanmış tarifler")) { model.open() }
    }
}

/// Öğünlere göre tarifler ve seçilen tarifin sayfası. Kayıt eklemez; seçilen tarif öğün formuna taşınır.
struct RecipeSheet: View {
    let model: RecipeModel
    /// nil ise kişi öğün ekleyemez; düğme görünmez.
    let add: ((Recipe) -> Void)?
    let close: () -> Void

    var body: some View {
        // Tariften dönünce liste kaldığı yerde dursun diye altta kalır.
        ZStack {
            RecipeList(model: model, close: close).accessibilityHidden(model.shown != nil)
            if let recipe = model.shown { RecipePage(recipe: recipe, add: add) { model.shown = nil } }
        }
        .task(id: Language.code) { await model.load() }
    }
}

private struct RecipeList: View {
    let model: RecipeModel
    let close: () -> Void
    @State private var filter: RecipeFilter?
    /// Bütün tarifleri açılan öğün.
    @State private var whole: Recipe.Meal?

    var body: some View {
        Page {
            VStack(alignment: .leading, spacing: 20) {
                SheetHeader(title: tr("Tarifler"), closeLabel: tr("Kapat"), close: close)
                if let failure = model.failure {
                    VStack(spacing: 12) {
                        Notice { WarningText(tr("Tarifler alınamadı.") + " " + failure) }
                        Button(tr("Yeniden dene")) { Task { await model.load() } }.buttonStyle(SecondaryButtonStyle())
                    }
                    .padding(.horizontal, 20)
                }
                if let recipes = model.recipes { list(recipes) } else if model.failure == nil {
                    ProgressView(tr("Yükleniyor…")).frame(maxWidth: .infinity).padding(.top, 120)
                }
            }
        }
    }

    @ViewBuilder
    private func list(_ recipes: [Recipe]) -> some View {
        if filter == nil, let recipe = recipes.suggestion(at: .now) {
            VStack(alignment: .leading, spacing: 10) {
                Text(tr("Sıradaki öğün için: {0}", recipe.meal.title)).sectionTitle()
                RecipeTile(recipe: recipe, height: 200) { model.shown = recipe }
            }
            .padding(.horizontal, 20)
        }
        let filters = RecipeFilter.allCases
        VStack(alignment: .leading, spacing: 10) {
            Text(tr("Süz")).sectionTitle()
            Chips(options: filters.map(\.title), chosen: filter.flatMap(filters.firstIndex)) { filter = filter == filters[$0] ? nil : filters[$0] }
            if filter == .noGluten { muted(tr("Paketli ürünlere gluten bulaşmış olabilir; etiketini yine kontrol edin.")) }
        }
        .padding(.horizontal, 20)
        ForEach(Recipe.Meal.allCases, id: \.self) { meal in
            let found = recipes.of(meal, filter)
            if !found.isEmpty { section(meal, found) }
        }
        muted(tr("Karbonhidrat, malzemelerin gramından hesaplanır; lif hariçtir. Tarifler tedavi önerisi değildir."))
            .padding(.horizontal, 20)
    }

    private func section(_ meal: Recipe.Meal, _ recipes: [Recipe]) -> some View {
        let open = whole == meal
        return VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text(meal.title).sectionTitle()
                Spacer(minLength: 12)
                if recipes.count > 2 {
                    Button(open ? tr("Daha az göster") : tr("Tümünü gör ({0})", recipes.count)) { whole = open ? nil : meal }
                        .buttonStyle(.plain)
                        .type(.bodyStrong)
                        .foregroundStyle(Palette.accent)
                        .frame(minHeight: 44)
                        .accessibilityLabel("\(meal.title), \(open ? tr("Daha az göster") : tr("Tümünü gör ({0})", recipes.count))")
                }
            }
            .padding(.horizontal, 20)
            if open {
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 240), spacing: 12, alignment: .top)], spacing: 12) {
                    ForEach(recipes) { recipe in RecipeTile(recipe: recipe, height: 170) { model.shown = recipe } }
                }
                .padding(.horizontal, 20)
            } else {
                ScrollView(.horizontal) {
                    HStack(alignment: .top, spacing: 12) {
                        ForEach(recipes) { recipe in RecipeTile(recipe: recipe, height: 140) { model.shown = recipe }.frame(width: 236) }
                    }
                    .padding(.horizontal, 20)
                }
                .scrollIndicators(.hidden)
            }
        }
    }
}

/// Çizimin zemini saydamdır; rengini seçili görünüm verir.
private struct RecipePicture: View {
    let recipe: Recipe
    let height: CGFloat
    @Environment(\.design) private var design

    private var ground: Color {
        switch recipe.meal {
        case .breakfast: Palette.mealSoft
        case .lunch: Palette.accentSoft
        case .dinner: Palette.glucoseBand
        case .snack: Palette.insulinSoft
        }
    }

    var body: some View {
        let _ = design
        ground.frame(height: height)
            .overlay {
                if let file = Bundle.main.url(forResource: recipe.picture, withExtension: "webp"), let image = UIImage(contentsOfFile: file.path) {
                    Image(uiImage: image).resizable().scaledToFit().padding(.vertical, 6)
                }
            }
            .clipped()
            .accessibilityHidden(true)
    }
}

/// Listedeki kart. En büyük sayı bir porsiyonun karbonhidratıdır.
private struct RecipeTile: View {
    let recipe: Recipe
    let height: CGFloat
    let open: () -> Void

    var body: some View {
        Button(action: open) {
            VStack(alignment: .leading, spacing: 0) {
                RecipePicture(recipe: recipe, height: height)
                VStack(alignment: .leading, spacing: 4) {
                    Text(recipe.name).type(.bodyStrong)
                    Text(tr("{0} g karbonhidrat", recipe.carbs.amount)).type(.section).foregroundStyle(Palette.meal)
                    Text(tr("{0} dk · {1} kcal", recipe.minutes, Int(recipe.perServing.kcal.rounded()))).type(.secondary).foregroundStyle(Palette.textMuted)
                }
                .multilineTextAlignment(.leading)
                .padding(14)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Palette.surface)
            .clipShape(RoundedRectangle(cornerRadius: Corner.card, style: .continuous))
            .outlined(Corner.card)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

private struct RecipePage: View {
    private enum Part { case recipe, nutrition }

    let recipe: Recipe
    let add: ((Recipe) -> Void)?
    let back: () -> Void
    @State private var part = Part.recipe
    @State private var servings: Int
    @Environment(\.dynamicTypeSize) private var typeSize

    init(recipe: Recipe, add: ((Recipe) -> Void)?, back: @escaping () -> Void) {
        (self.recipe, self.add, self.back) = (recipe, add, back)
        _servings = State(initialValue: recipe.servings)
    }

    var body: some View {
        Page {
            VStack(alignment: .leading, spacing: 20) {
                HStack(spacing: 14) {
                    SquareButton(symbol: "chevron.left", label: tr("Tariflere dön"), action: back)
                    Text(recipe.name).type(.title).accessibilityAddTraits(.isHeader)
                    Spacer(minLength: 0)
                }
                .padding(.top, 20)
                RecipePicture(recipe: recipe, height: 250).clipShape(RoundedRectangle(cornerRadius: Corner.card, style: .continuous))
                Text(recipe.about).type(.body)
                carbs
                facts
                Segments(label: tr("Bölüm"), options: [(.recipe, tr("Tarif")), (.nutrition, tr("Besin değerleri"))], selection: $part)
                switch part {
                case .recipe: method
                case .nutrition: nutrition
                }
            }
            .padding(.horizontal, 20)
        }
        .background(Palette.background)
        .safeAreaInset(edge: .bottom, spacing: 0) {
            if let add { SubmitBar(title: tr("Öğüne ekle"), message: nil, enabled: true) { add(recipe) } }
        }
    }

    private var carbs: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(tr("{0} g", recipe.carbs.amount)).type(.total).foregroundStyle(Palette.meal)
            Text(recipe.serving.map { tr("karbonhidrat, 1 porsiyonda ({0})", $0) } ?? tr("karbonhidrat, 1 porsiyonda")).type(.bodyStrong)
            muted(tr("{0} g arası olabilir. Malzemeleri tartmak ve yemeği eşit porsiyonlara bölmek aralığı daraltır.", recipe.carbs.range))
        }
        .card()
        .accessibilityElement(children: .combine)
    }

    private var facts: some View {
        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 8, alignment: .top), count: typeSize.isAccessibilitySize ? 1 : 2), spacing: 8) {
            fact(tr("Hazırlama"), tr("{0} dakika", recipe.prepMinutes))
            fact(tr("Pişirme"), recipe.cookMinutes == 0 ? tr("Pişmez") : tr("{0} dakika", recipe.cookMinutes))
            fact(tr("Zorluk"), recipe.difficulty)
            fact(tr("Enerji"), tr("{0} kcal", Int(recipe.perServing.kcal.rounded())))
        }
    }

    private func fact(_ name: String, _ value: String) -> some View {
        VStack(alignment: .leading, spacing: 1) {
            Text(name).type(.secondary).foregroundStyle(Palette.textMuted)
            Text(value).type(.section)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(12)
        .background(Palette.surface, in: RoundedRectangle(cornerRadius: Corner.control, style: .continuous))
        .outlined(Corner.control)
        .accessibilityElement(children: .combine)
    }

    // MARK: Tarif

    @ViewBuilder
    private var method: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(tr("Malzemeler")).sectionTitle()
            HStack(spacing: 12) {
                Text(tr("{0} porsiyon", servings)).type(.section).frame(maxWidth: .infinity, alignment: .leading)
                SquareButton(symbol: "minus", label: tr("Porsiyonu azalt")) { servings -= 1 }.disabled(servings <= 1)
                SquareButton(symbol: "plus", label: tr("Porsiyonu artır")) { servings += 1 }.disabled(servings >= 12)
            }
            muted(tr("Porsiyon sayısı malzemeleri değiştirir; bir porsiyonun karbonhidratı aynı kalır."))
            VStack(spacing: 0) {
                ForEach(Array(recipe.ingredients.enumerated()), id: \.offset) { _, ingredient in
                    let layout = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 2)) : AnyLayout(HStackLayout(spacing: 12))
                    layout {
                        VStack(alignment: .leading, spacing: 1) {
                            Text(ingredient.name).type(.bodyStrong)
                            Text(recipe.carbs(ingredient, servings: servings)).type(.secondary).foregroundStyle(Palette.textMuted)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        Text(recipe.amount(ingredient, servings: servings)).type(.body).multilineTextAlignment(typeSize.isAccessibilitySize ? .leading : .trailing)
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 10)
                    .rowLine()
                    .accessibilityElement(children: .combine)
                }
            }
            .rowCard()
        }
        VStack(alignment: .leading, spacing: 10) {
            Text(tr("Yapılışı")).sectionTitle()
            VStack(alignment: .leading, spacing: 14) {
                ForEach(Array(recipe.steps.enumerated()), id: \.offset) { index, step in
                    HStack(alignment: .firstTextBaseline, spacing: 12) {
                        Text(verbatim: "\(index + 1)").type(.section).foregroundStyle(Palette.accent).frame(minWidth: 20, alignment: .leading)
                        Text(step).type(.body)
                    }
                    .accessibilityElement(children: .combine)
                }
            }
            .card()
        }
    }

    // MARK: Besin değerleri

    @ViewBuilder
    private var nutrition: some View {
        let one = recipe.perServing
        VStack(alignment: .leading, spacing: 10) {
            Text(tr("1 porsiyonda")).sectionTitle()
            VStack(spacing: 0) {
                value(tr("Karbonhidrat (lif hariç)"), tr("{0} g", recipe.carbs.amount))
                value(tr("Lif"), grams(one.fiber))
                value(tr("Protein"), grams(one.protein))
                value(tr("Yağ"), grams(one.fat))
                value(tr("Enerji"), tr("{0} kcal", Int(one.kcal.rounded())))
            }
            .rowCard()
        }
        if let allergens = recipe.allergens {
            VStack(alignment: .leading, spacing: 4) {
                Text(tr("İçinde var: {0}", allergens)).type(.bodyStrong)
                muted(tr("Alerjiniz varsa paketli ürünlerin etiketini de kontrol edin."))
            }
            .card()
        }
        Notice { Text(tr("Yağı veya proteini yüksek öğünler şekeri birkaç saat sonra da yükseltebilir; sonraki saatlerde ölçüme bakın.")) }
        Notice { Text(tr("Tarifler düşük şekeri düzeltmek için uygun değildir. Düşük şekerde hızlı etkili şeker alın.")) }
        muted(tr("Karbonhidrat uygulamanın yiyecek listesinden ve ABD Tarım Bakanlığı'nın FoodData Central verisinden, diğer değerler FoodData Central'dan hesaplanmıştır."))
    }

    private func grams(_ value: Double) -> String { tr("{0} g", Int(value.rounded())) }

    private func value(_ name: String, _ amount: String) -> some View {
        HStack {
            Text(name).type(.body)
            Spacer(minLength: 12)
            Text(amount).type(.bodyStrong)
        }
        .padding(.horizontal, 16)
        .tall(48)
        .rowLine()
        .accessibilityElement(children: .combine)
    }
}
