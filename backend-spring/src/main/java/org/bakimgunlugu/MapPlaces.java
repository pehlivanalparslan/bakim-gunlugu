package org.bakimgunlugu;

import java.io.IOException;
import java.net.http.HttpRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * OpenStreetMap (© OpenStreetMap katkıda bulunanlar, ODbL), Overpass servisiyle. Bütün dünyayı kapsar; gönüllülerin yazdığı veridir,
 * eksik veya eski olabilir. overpass-api.de kendi kurallarına göre uygulamalarda kullanılamaz.
 */
final class MapPlaces implements Places {
    /** Az sonuç çıkarsa alan büyütülür; Overpass uzaklığa göre sıralamadığı için sonuç sayısı sınırlanmaz. */
    private static final int[] HOSPITAL_METRES = {5_000, 20_000, 60_000}, PHARMACY_METRES = {1_500, 8_000, 40_000};
    private static final int ENOUGH = 3, SAME_PLACE_METRES = 200;

    private final PlacesHttp http;
    private final JsonMapper json;
    private final String url;

    MapPlaces(PlacesHttp http, JsonMapper json, String url) {
        this.http = http;
        this.json = json;
        this.url = url;
    }

    @Override
    public Found near(Kind kind, Spot spot) throws IOException, InterruptedException {
        Found found = null;
        for (var metres : kind == Kind.hospital ? HOSPITAL_METRES : PHARMACY_METRES) {
            found = ask(kind, spot, metres);
            if (found.places().size() >= ENOUGH) break;
        }
        return found;
    }

    private Found ask(Kind kind, Spot spot, int metres) throws IOException, InterruptedException {
        var query = String.format(Locale.ROOT, """
                [out:json][timeout:15];
                is_in(%2$.3f,%3$.3f)->.here;
                area.here["ISO3166-1"]["admin_level"="2"];
                out tags;
                nwr["amenity"="%1$s"](around:%4$d,%2$.3f,%3$.3f);
                out tags center;
                """, kind, spot.latitude(), spot.longitude(), metres);
        try {
            var reply = json.readTree(http.send(PlacesHttp.to(url).header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString("data=" + NewsHttp.encode(query)))));
            // Süresi dolan sorgu 200 ve yarım liste döndürür; nedeni remark alanındadır.
            if (reply.has("remark") || !reply.path("elements").isArray()) throw new IOException("Eksik yanıt");
            String country = null;
            var places = new ArrayList<Place>();
            for (var element : reply.path("elements")) {
                if (element.path("type").asString("").equals("area")) {
                    var code = tag(element, "ISO3166-1");
                    if (code != null && code.matches("[A-Z]{2}")) country = code;
                } else {
                    place(element, spot).ifPresent(places::add);
                }
            }
            return new Found(country, distinct(places.stream().sorted(NEAREST).toList()));
        } catch (JacksonException e) {
            throw new IOException("Yanıt okunamadı");
        }
    }

    private static Optional<Place> place(JsonNode element, Spot spot) {
        var at = element.has("center") ? element.path("center") : element;
        if (!at.path("lat").isNumber() || !at.path("lon").isNumber()) return Optional.empty();
        double latitude = at.path("lat").asDouble(), longitude = at.path("lon").asDouble();
        var emergency = tag(element, "emergency");
        var address = Stream.of(tag(element, "addr:street"), tag(element, "addr:housenumber"), tag(element, "addr:district"), tag(element, "addr:city"))
                .filter(Objects::nonNull).collect(Collectors.joining(" "));
        return Optional.of(new Place(tag(element, "name"), phone(first(tag(element, "phone"), tag(element, "contact:phone"))), address.isEmpty() ? null : address,
                "yes".equals(emergency) ? Boolean.TRUE : "no".equals(emergency) ? Boolean.FALSE : null, tag(element, "opening_hours"), null,
                latitude, longitude, spot.metresTo(latitude, longitude)));
    }

    /** Aynı hastane hem bina hem nokta olarak yazılmış olabilir. */
    private static List<Place> distinct(List<Place> places) {
        var kept = new ArrayList<Place>();
        for (var p : places) {
            var twin = kept.stream().anyMatch(k -> p.name() != null && p.name().equalsIgnoreCase(k.name())
                    && new Spot(k.latitude(), k.longitude()).metresTo(p.latitude(), p.longitude()) < SAME_PLACE_METRES);
            if (!twin) kept.add(p);
            if (kept.size() == SHOWN) break;
        }
        return kept;
    }

    /** Birden çok numara noktalı virgülle yazılır; ilki alınır. */
    static String phone(String text) {
        if (text == null) return null;
        var first = text.split("[;,/]")[0].strip();
        return first.matches("\\+?[\\d\\s().-]{3,25}") ? first : null;
    }

    private static String first(String a, String b) {
        return a != null ? a : b;
    }

    private static String tag(JsonNode element, String name) {
        var value = element.path("tags").path(name).asString("").strip();
        return value.isEmpty() ? null : value.length() > 200 ? value.substring(0, 200) : value;
    }
}
