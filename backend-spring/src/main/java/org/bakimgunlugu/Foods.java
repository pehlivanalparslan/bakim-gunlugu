package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.trOf;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Karbonhidrat tahmininde kullanılan yiyecek tablosu (contract/foods.json). Değerler yaklaşıktır. */
@Component
class Foods {
    record Portion(String label, double grams) {}

    /**
     * @param group listede altında göründüğü başlık; kişinin kendi besininde yoktur
     * @param photo yiyeceğin İngilizce tanımı; yalnız fotoğraf tanımada kullanılır, istemciye gönderilmez
     * @param margin miktar porsiyonla seçilince karbonhidratın iki yana sapabileceği oran
     * @param measure miktarın birimi: g veya ml; null ise gram
     * @param staple listede öne çıkarılan temel yiyecek
     * @param own kişinin kendi kaydettiği besin
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Food(String id, String group, String name, @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String photo,
                double carbsPer100g, double margin, List<Portion> portions, String measure, Boolean own, Boolean staple) {}

    private final List<Food> all;

    Foods(JsonMapper json) throws IOException {
        try (var in = new ClassPathResource("foods.json").getInputStream()) {
            all = List.of(json.readValue(in, Food[].class));
        }
    }

    List<Food> all() {
        return all.stream().map(Foods::translated).toList();
    }

    Optional<Food> find(String id) {
        return all.stream().filter(f -> f.id().equals(id)).findFirst().map(Foods::translated);
    }

    /** Yiyecek ve porsiyon adları da contract/i18n içindedir. */
    private static Food translated(Food f) {
        return new Food(f.id(), trOf(f.group()), trOf(f.name()), f.photo(), f.carbsPer100g(), f.margin(), f.portions().stream().map(p -> new Portion(trOf(p.label()), p.grams())).toList(), f.measure(), f.own(), f.staple());
    }
}
