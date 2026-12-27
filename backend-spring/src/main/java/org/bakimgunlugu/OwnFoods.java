package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import java.math.BigDecimal;
import java.text.Collator;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/** Paketli besinlerin, kişinin etiketle karşılaştırıp kaydettiği değerleri. Fotoğraf sunucuya gelmez. */
@Component
class OwnFoods {
    private static final Locale TURKISH = Locale.forLanguageTag("tr");

    /**
     * @param carbsPer100g 100 g'daki, {@code measure} "ml" ise 100 ml'deki karbonhidrat
     * @param portion etiketteki porsiyonun gramı veya mililitresi; yazmıyorsa null
     */
    record Input(String name, BigDecimal carbsPer100g, BigDecimal portion, String measure) {
        /** Sınırlar yazım hatasını yakalar. Yoğun şurubun 100 ml'si 100 g'dan ağırdır. */
        void check() {
            require(name != null && !name.isBlank() && name.strip().length() <= 100, tr("Besin adı 1 ile 100 karakter arasında olmalı"));
            require("g".equals(measure) || "ml".equals(measure), tr("Ölçü g veya ml olmalı"));
            require(between(carbsPer100g, BigDecimal.ZERO, "ml".equals(measure) ? "150" : "100"), tr("100 g veya 100 ml içindeki karbonhidrat olanaksız; etiketi yeniden kontrol edin"));
            require(portion == null || portion.signum() > 0 && between(portion, BigDecimal.ZERO, "2000"), tr("Porsiyon 0 ile 2000 arasında olmalı"));
        }

        private static boolean between(BigDecimal value, BigDecimal min, String max) {
            return value != null && value.compareTo(min) >= 0 && value.compareTo(new BigDecimal(max)) <= 0;
        }

        private static void require(boolean valid, String message) {
            if (!valid) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
        }
    }

    private record Stored(String id, Input food) {}

    private final JdbcClient db;
    private final Seal seal;
    private final JsonMapper json;
    private final TransactionTemplate transaction;

    OwnFoods(JdbcClient db, Seal seal, JsonMapper json, TransactionTemplate transaction) {
        this.db = db;
        this.seal = seal;
        this.json = json;
        this.transaction = transaction;
    }

    List<Foods.Food> all() {
        return stored().stream().map(s -> new Foods.Food(s.id(), null, s.food().name(), null, s.food().carbsPer100g().doubleValue(), MealController.LABEL_MARGIN,
                s.food().portion() == null ? List.of() : List.of(new Foods.Portion(tr("porsiyon"), s.food().portion().doubleValue())), s.food().measure(), true, null)).toList();
    }

    /** Aynı adla kaydedilen, eskisinin yerine geçer: ürünün içeriği değişince listede iki farklı değer kalmaz. */
    void save(UUID id, Input input) {
        input.check();
        var food = new Input(input.name().strip(), input.carbsPer100g(), input.portion(), input.measure());
        transaction.executeWithoutResult(status -> {
            for (var old : stored()) {
                if (key(old.food()).equals(key(food))) delete(UUID.fromString(old.id()));
            }
            // Ek veri "food/" ile başlar: içerik başka bir tabloya taşınamaz.
            db.sql("INSERT INTO sealed_food (id, payload) VALUES (:id, :payload) ON CONFLICT (id) DO UPDATE SET payload = excluded.payload")
                    .param("id", id.toString()).param("payload", seal.close("food/" + id, json.writeValueAsBytes(food))).update();
        });
    }

    void delete(UUID id) {
        db.sql("DELETE FROM sealed_food WHERE id = :id").param("id", id.toString()).update();
    }

    private static String key(Input food) {
        return food.name().toLowerCase(TURKISH);
    }

    private List<Stored> stored() {
        return db.sql("SELECT id, payload FROM sealed_food").query((row, n) -> {
            var id = row.getString("id");
            return new Stored(id, json.readValue(seal.open("food/" + id, row.getBytes("payload")), Input.class));
        }).list().stream().sorted(Comparator.comparing(s -> s.food().name(), Collator.getInstance(TURKISH))).toList();
    }
}
