package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import java.time.Duration;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class MealPhotoSetup {
    @Bean
    static MealPhoto mealPhoto(@Value("${photo.service}") MealPhoto.Kind kind, @Value("${photo.model}") String model, Mode mode, Foods foods) {
        return switch (kind) {
            case none -> new None();
            case test -> {
                // Uydurma karbonhidrat gerçek günlüğe, oradan da doz kararına karışmasın.
                if (mode.personal()) throw new IllegalStateException("photo.service=test yalnız örnek kipte kullanılır");
                yield new TestMealPhoto(foods);
            }
            // Anahtar ANTHROPIC_API_KEY ortam değişkeninden okunur.
            case claude -> new ClaudeMealPhoto(AnthropicOkHttpClient.builder().fromEnv().timeout(Duration.ofSeconds(60)).maxRetries(1).build(), foods, model);
        };
    }

    /** Servis bağlı değil; yiyecek listeden seçilir. */
    private static class None implements MealPhoto {
        @Override
        public Kind kind() {
            return Kind.none;
        }

        @Override
        public List<Item> look(byte[] jpeg) throws Unavailable {
            throw new Unavailable(tr("Fotoğraf servisi bağlı değil"), null);
        }
    }
}
