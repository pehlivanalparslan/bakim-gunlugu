package org.bakimgunlugu;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.text.Collator;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Türkiye dışındaki ülkeler ve saat dilimleri (contract/travel-zones.json). Kaynak IANA tz veritabanının zone.tab dosyasıdır (kamu malı);
 * aynı ülkede saati hep aynı olan dilimlerden yalnız ilki alınmıştır.
 */
final class TravelZones {
    /** zones: birden çoksa kişi seçer. */
    record Country(String code, String name, List<Zone> zones) {}

    record Zone(String id, String name) {}

    private static final Map<String, List<String>> ALL = load();

    private TravelZones() {}

    static boolean has(String country) {
        return ALL.containsKey(country);
    }

    static List<String> of(String country) {
        return ALL.getOrDefault(country, List.of());
    }

    static Map<String, List<String>> all() {
        return ALL;
    }

    /** Ülke adları isteğin dilinde ve o dilin sırasındadır. */
    static List<Country> countries() {
        return ALL.entrySet().stream().map(e -> new Country(e.getKey(), name(e.getKey()), e.getValue().stream().map(z -> new Zone(z, city(z))).toList()))
                .sorted(Comparator.comparing(Country::name, Collator.getInstance(Texts.locale()))).toList();
    }

    static String name(String country) {
        return new Locale.Builder().setRegion(country).build().getDisplayCountry(Texts.locale());
    }

    private static String city(String zone) {
        return zone.substring(zone.lastIndexOf('/') + 1).replace('_', ' ');
    }

    private static Map<String, List<String>> load() {
        try (var in = new ClassPathResource("travel-zones.json").getInputStream()) {
            return new TreeMap<>(new JsonMapper().readValue(in, new TypeReference<Map<String, List<String>>>() {}));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
