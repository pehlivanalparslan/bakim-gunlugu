package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.trKey;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;
import java.util.Set;

/**
 * Paketler. Canlı şeker, uyarılar, kilit ekranı, elle kayıt, doz hesabı, 7 ve 14 günlük rapor ve kişinin verisini indirmesi hiçbir pakete bağlı
 * değildir; bu yüzden burada adları da geçmez.
 */
enum Plan {
    FREE(trKey("Ücretsiz"), 1, 2, Set.of()),
    INDIVIDUAL(trKey("Bireysel"), 1, 2, Set.of(Feature.AI, Feature.PHOTO, Feature.LONG_REPORTS, Feature.VISIT_SUMMARY, Feature.RATIO_ESTIMATE, Feature.APPOINTMENTS, Feature.DESIGNS)),
    FAMILY(trKey("Aile"), 10, null, Set.of(Feature.values()));

    /** Paketle açılan özellikler. */
    enum Feature {
        AI(trKey("Yapay zeka yorumu")),
        PHOTO(trKey("Fotoğraftan karbonhidrat tahmini")),
        LONG_REPORTS(trKey("30 ve 90 günlük raporlar")),
        VISIT_SUMMARY(trKey("Randevu özeti")),
        RATIO_ESTIMATE(trKey("Kayıtlardan K/İ ve İDF hesabı")),
        TASKS(trKey("Bakım görevleri")),
        APPOINTMENTS(trKey("Uzmanla görüntülü görüşme")),
        /** Yalnız istemciler denetler. */
        DESIGNS(trKey("Bütün tasarımlar"));

        final String title;

        Feature(String title) {
            this.title = title;
        }

        @JsonValue
        String code() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    final String title;
    final int diaries;
    /** null: sınırsız. */
    final Integer caregivers;
    final Set<Feature> features;

    Plan(String title, int diaries, Integer caregivers, Set<Feature> features) {
        this.title = title;
        this.diaries = diaries;
        this.caregivers = caregivers;
        this.features = features;
    }

    @JsonValue
    String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** Özelliği içeren en küçük paket. */
    static Plan with(Feature feature) {
        return INDIVIDUAL.features.contains(feature) ? INDIVIDUAL : FAMILY;
    }
}
