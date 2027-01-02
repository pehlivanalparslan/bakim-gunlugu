package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.trOf;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.ToDoubleFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tarifler (contract/recipes.json). Karbonhidrat dosyada yazmaz, malzemelerin gramından hesaplanır; listede olan malzemede yiyecek tablosunun değeri
 * kullanılır ki aynı yiyecek iki yerde farklı sayılmasın.
 */
@Component
class Recipes {
    /** Malzemeler tartılsa da ürün farkı ve porsiyonlara eşit bölmenin payı kalır. Varsayımdır, ölçülmedi. */
    static final double MARGIN = 0.25;

    enum Meal { breakfast, lunch, dinner, snack }

    /**
     * @param food yiyecek tablosundaki karşılığı; null ise karbonhidrat {@code carbsPer100g} alanındadır
     * @param fdc enerji, protein, yağ ve lif değerlerinin (food yoksa karbonhidratın da) FoodData Central kaydı
     * @param contains alerjenler
     */
    record Ingredient(String id, String name, String food, Double carbsPer100g, double kcal, double protein, double fat, double fiber, int fdc, List<String> contains) {}

    record Amount(String id, double grams, Double amount, String unit) {}

    record Recipe(String id, Meal meal, String name, String about, int servings, String serving, int prepMinutes, int cookMinutes, int level, List<Amount> ingredients, List<String> steps) {}

    private record Book(List<Ingredient> ingredients, List<Recipe> recipes) {}

    /** Bir porsiyondaki değerler. Karbonhidrat lif hariçtir. */
    record Nutrition(double carbs, double kcal, double protein, double fat, double fiber) {}

    /** @param carbs tarifin tamamındaki bu malzemenin karbonhidratı */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record IngredientView(String name, double grams, Double amount, String unit, double carbs) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record RecipeView(String id, Meal meal, String name, String about, int servings, String serving, int prepMinutes, int cookMinutes, int level, double margin,
                      Nutrition perServing, List<String> contains, List<IngredientView> ingredients, List<String> steps) {}

    private final List<Recipe> all;
    private final Map<String, Ingredient> ingredients;
    private final Foods foods;

    Recipes(Foods foods, JsonMapper json) throws IOException {
        this.foods = foods;
        try (var in = new ClassPathResource("recipes.json").getInputStream()) {
            var book = json.readValue(in, Book.class);
            all = book.recipes();
            ingredients = book.ingredients().stream().collect(Collectors.toMap(Ingredient::id, Function.identity()));
        }
    }

    List<RecipeView> all() {
        return all.stream().map(this::view).toList();
    }

    private RecipeView view(Recipe r) {
        var parts = r.ingredients().stream()
                .map(a -> new IngredientView(trOf(find(a).name()), a.grams(), a.amount(), a.unit() == null ? null : trOf(a.unit()), round(a.grams() * carbs(find(a)) / 100))).toList();
        var perServing = new Nutrition(share(r, this::carbs), share(r, Ingredient::kcal), share(r, Ingredient::protein), share(r, Ingredient::fat), share(r, Ingredient::fiber));
        var contains = r.ingredients().stream().map(a -> find(a).contains()).flatMap(c -> c == null ? Stream.empty() : c.stream()).distinct().sorted().toList();
        return new RecipeView(r.id(), r.meal(), trOf(r.name()), trOf(r.about()), r.servings(), r.serving() == null ? null : trOf(r.serving()), r.prepMinutes(), r.cookMinutes(),
                r.level(), MARGIN, perServing, contains, parts, r.steps().stream().map(s -> trOf(s)).toList());
    }

    private Ingredient find(Amount amount) {
        var found = ingredients.get(amount.id());
        if (found == null) throw new IllegalStateException("recipes.json: bilinmeyen malzeme " + amount.id());
        return found;
    }

    private double carbs(Ingredient i) {
        if (i.food() == null) return i.carbsPer100g();
        return foods.find(i.food()).orElseThrow(() -> new IllegalStateException("recipes.json: yiyecek tablosunda yok: " + i.food())).carbsPer100g();
    }

    private double share(Recipe r, ToDoubleFunction<Ingredient> per100g) {
        return round(r.ingredients().stream().mapToDouble(a -> a.grams() * per100g.applyAsDouble(find(a)) / 100).sum() / r.servings());
    }

    private static double round(double value) {
        return Math.round(value * 10) / 10.0;
    }
}
