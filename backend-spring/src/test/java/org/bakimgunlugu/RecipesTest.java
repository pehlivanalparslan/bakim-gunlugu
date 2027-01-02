package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Tarif dosyasının tutarlılığı ve porsiyon karbonhidratının malzemelerden hesaplanması. */
class RecipesTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static Recipes recipes() throws Exception {
        return new Recipes(new Foods(JSON), JSON);
    }

    /** Elle hesap: elma 120 g × 12 + fıstık ezmesi 16 g × 17,3 + tarçın 1 g × 27,5 = 14,4 + 2,768 + 0,275 = 17,4 g. */
    @Test
    void carbsComeFromTheIngredients() throws Exception {
        var apple = recipes().all().stream().filter(r -> r.id().equals("fistik-ezmeli-elma")).findFirst().orElseThrow();
        assertEquals(1, apple.servings());
        assertEquals(17.4, apple.perServing().carbs());
        assertEquals(14.4, apple.ingredients().getFirst().carbs());
        assertEquals(java.util.List.of("peanut"), apple.contains());
    }

    @Test
    void everyRecipeIsWholeAndHasItsPicture() throws Exception {
        var all = recipes().all();
        var ids = new HashSet<String>();
        for (var r : all) {
            assertTrue(ids.add(r.id()), r.id());
            assertTrue(r.servings() > 0 && r.level() >= 1 && r.level() <= 3 && r.prepMinutes() > 0 && r.cookMinutes() >= 0, r.id());
            assertTrue(r.ingredients().size() >= 3 && r.steps().size() >= 2, r.id());
            assertTrue(r.ingredients().stream().allMatch(i -> i.grams() > 0 && (i.unit() == null) == (i.amount() == null)), r.id());
            assertEquals(r.perServing().carbs(), r.ingredients().stream().mapToDouble(Recipes.IngredientView::carbs).sum() / r.servings(), 0.2, r.id());
            assertTrue(Files.size(Path.of("../contract/recipes/tarif-" + r.id() + ".webp")) > 1000, r.id());
        }
        for (var meal : Recipes.Meal.values()) assertTrue(all.stream().filter(r -> r.meal() == meal).count() >= 6, meal.name());
        try (var pictures = Files.list(Path.of("../contract/recipes"))) {
            assertEquals(ids, pictures.map(p -> p.getFileName().toString().replaceAll("^tarif-|\\.webp$", "")).collect(Collectors.toSet()));
        }
    }

    /** Seçim ölçütleri README'dedir: porsiyonda en çok 45 g, ara öğünde en çok 30 g karbonhidrat; şeker, bal, pekmez, beyaz un ve beyaz pirinç yok. */
    @Test
    void recipesFitTheSelectionRules() throws Exception {
        for (var r : recipes().all()) {
            assertTrue(r.perServing().carbs() <= (r.meal() == Recipes.Meal.snack ? 30 : 45), r.id());
            var energy = 4 * (r.perServing().carbs() + r.perServing().protein()) + 9 * r.perServing().fat() + 2 * r.perServing().fiber();
            assertEquals(1, energy / r.perServing().kcal(), 0.08, r.id() + ": enerji, karbonhidrat ve diğer değerlerle tutmuyor");
        }
        var foods = JSON.readTree(Files.readString(Path.of("../contract/recipes.json"))).get("ingredients");
        for (var sugar : Arrays.asList("bal", "pekmez", "recel", "toz-seker", "kup-seker", "un", "pilav", "nar-eksisi")) {
            assertFalse(foods.valueStream().anyMatch(i -> i.path("food").asString("").equals(sugar)), sugar);
        }
    }
}
