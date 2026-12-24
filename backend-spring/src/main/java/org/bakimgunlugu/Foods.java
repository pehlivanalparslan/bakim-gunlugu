package org.bakimgunlugu;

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
     * @param photo yiyeceğin İngilizce tanımı; yalnız fotoğraf tanımada kullanılır, istemciye gönderilmez
     * @param margin miktar porsiyonla seçilince karbonhidratın iki yana sapabileceği oran
     */
    record Food(String id, String name, @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String photo,
                double carbsPer100g, double margin, List<Portion> portions) {}

    private final List<Food> all;

    Foods(JsonMapper json) throws IOException {
        try (var in = new ClassPathResource("foods.json").getInputStream()) {
            all = List.of(json.readValue(in, Food[].class));
        }
    }

    List<Food> all() {
        return all;
    }

    Optional<Food> find(String id) {
        return all.stream().filter(f -> f.id().equals(id)).findFirst();
    }
}
