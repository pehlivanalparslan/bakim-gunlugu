package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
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

    record FoodTable(MealPhoto.Kind photo, double weighedMargin, double photoMargin, List<Foods.Food> foods) {}

    record PhotoResult(boolean test, List<MealPhoto.Item> items) {}

    private final Foods foods;
    private final MealPhoto photo;

    MealController(Foods foods, MealPhoto photo) {
        this.foods = foods;
        this.photo = photo;
    }

    @GetMapping("/api/v1/foods")
    FoodTable foods() {
        return new FoodTable(photo.kind(), WEIGHED_MARGIN, PHOTO_MARGIN, foods.all());
    }

    @PostMapping(path = "/api/v1/meal-photo", consumes = MediaType.IMAGE_JPEG_VALUE)
    PhotoResult look(InputStream body) throws IOException {
        var jpeg = body.readNBytes(MAX_BYTES + 1);
        if (jpeg.length > MAX_BYTES) throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE, tr("Fotoğraf çok büyük"));
        if (jpeg.length < 3 || (jpeg[0] & 0xff) != 0xff || (jpeg[1] & 0xff) != 0xd8 || (jpeg[2] & 0xff) != 0xff) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, tr("Fotoğraf JPEG biçiminde olmalı"));
        }
        try {
            return new PhotoResult(photo.kind() == MealPhoto.Kind.test, photo.look(jpeg));
        } catch (MealPhoto.Unavailable e) {
            LoggerFactory.getLogger(MealController.class).warn("Fotoğraf incelenemedi: {}", e.getMessage(), e.getCause());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, tr("Fotoğraf incelenemedi"));
        }
    }
}
