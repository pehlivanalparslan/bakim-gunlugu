package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Öğünün karbonhidrat tahmini. Sonuç kaydedilmez; formu kullanıcı onaylayıp kaydeder. Doz hesaplanmaz. */
@RestController
class MealController {
    /** İstemciler fotoğrafı küçültüp gönderir; bu sınır yalnız hatalı isteği durdurur. */
    private static final int MAX_BYTES = 4_000_000;
    /** Tartılan yiyecekte tarif ve ürün farkı kalır. */
    private static final double WEIGHED_MARGIN = 0.15;
    /** Fotoğraftan gram tahmininin en küçük payı. Varsayımdır; gerçek servis bağlanınca tartılmış öğünlerle ölçülmelidir. */
    private static final double PHOTO_MARGIN = 0.35;

    /**
     * Etiketteki değerin kendi payı. Avrupa Komisyonu'nun kılavuzu 100 g'da 10-40 g karbonhidrat için %20 sapmayı kabul eder; daha az veya çok
     * karbonhidratlıda sınır gramla verilir (2 g ve 8 g).
     * https://assets.publishing.service.gov.uk/media/5a7cc3eced915d63cc65cb79/EU-Guidance-on-Tolerance.pdf
     */
    static final double LABEL_MARGIN = 0.2;

    record FoodTable(MealPhoto.Kind photo, double weighedMargin, double photoMargin, double labelMargin, List<Foods.Food> foods) {}

    record PhotoResult(boolean test, List<MealPhoto.Item> items) {}

    private final Foods foods;
    private final OwnFoods own;
    private final Recipes recipes;
    private final MealPhoto photo;
    private final Plans plans;

    MealController(Foods foods, OwnFoods own, Recipes recipes, MealPhoto photo, Plans plans) {
        this.foods = foods;
        this.own = own;
        this.recipes = recipes;
        this.photo = photo;
        this.plans = plans;
    }

    @GetMapping("/api/v1/foods")
    FoodTable foods(Person person) {
        // Kişinin kendi besinleri ne yediğini gösterir; öğünleri göremeyen onları da göremez.
        var all = Stream.concat(person.may(Permission.MEALS) ? own.all().stream() : Stream.empty(), foods.all().stream()).toList();
        return new FoodTable(photo.kind(), WEIGHED_MARGIN, PHOTO_MARGIN, LABEL_MARGIN, all);
    }

    @GetMapping("/api/v1/recipes")
    List<Recipes.RecipeView> recipes() {
        return recipes.all();
    }

    @PutMapping(path = "/api/v1/foods/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void saveFood(@PathVariable("id") UUID id, @RequestBody OwnFoods.Input food) {
        own.save(id, food);
    }

    @DeleteMapping("/api/v1/foods/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteFood(@PathVariable("id") UUID id) {
        own.delete(id);
    }

    @PostMapping(path = "/api/v1/meal-photo", consumes = MediaType.IMAGE_JPEG_VALUE)
    PhotoResult look(InputStream body) throws IOException {
        var jpeg = body.readNBytes(MAX_BYTES + 1);
        if (jpeg.length > MAX_BYTES) throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE, tr("Fotoğraf çok büyük"));
        if (jpeg.length < 3 || (jpeg[0] & 0xff) != 0xff || (jpeg[1] & 0xff) != 0xd8 || (jpeg[2] & 0xff) != 0xff) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, tr("Fotoğraf JPEG biçiminde olmalı"));
        }
        var giveBack = plans.take(Plans.Service.PHOTO);
        var done = false;
        try {
            var result = new PhotoResult(photo.kind() == MealPhoto.Kind.test, photo.look(jpeg));
            done = true;
            return result;
        } catch (MealPhoto.Unavailable e) {
            LoggerFactory.getLogger(MealController.class).warn("Fotoğraf incelenemedi: {}", e.getMessage(), e.getCause());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, tr("Fotoğraf incelenemedi"));
        } finally {
            if (!done) giveBack.run();
        }
    }
}
