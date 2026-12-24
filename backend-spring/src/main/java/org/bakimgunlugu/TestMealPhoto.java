package org.bakimgunlugu;

import java.util.Arrays;
import java.util.List;

/** Gerçek servis bağlanana kadar ekranı denemek için. Fotoğrafa bakmaz; sonuç uydurmadır ve yalnız örnek kipte kullanılır. */
class TestMealPhoto implements MealPhoto {
    private record Guess(String food, double grams) {}

    private static final List<List<Guess>> PLATES = List.of(
            List.of(new Guess("pilav", 170), new Guess("kuru-fasulye", 210), new Guess("cacik", 180)),
            List.of(new Guess("mercimek-corbasi", 260), new Guess("ekmek", 50)),
            List.of(new Guess("makarna", 220), new Guess("mevsim-salata", 120)),
            List.of(new Guess("simit", 105), new Guess("peynir", 40), new Guess("zeytin", 20)));

    private final Foods foods;

    TestMealPhoto(Foods foods) {
        this.foods = foods;
    }

    @Override
    public Kind kind() {
        return Kind.test;
    }

    /** Aynı fotoğraf hep aynı sonucu verir. */
    @Override
    public List<Item> look(byte[] jpeg) {
        return PLATES.get(Math.floorMod(Arrays.hashCode(jpeg), PLATES.size())).stream()
                .flatMap(g -> foods.find(g.food()).stream().map(f -> new Item(f.id(), f.name(), g.grams(), f.carbsPer100g(), f.margin()))).toList();
    }
}
