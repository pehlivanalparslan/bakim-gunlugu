package org.bakimgunlugu;

import java.io.IOException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.bakimgunlugu.Places.Place;
import org.bakimgunlugu.Places.Spot;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Türkiye'deki nöbetçi eczaneler, NosyAPI ile (ücretli, https://www.nosyapi.com/api/nobetci-eczane). Resmî kaynak değildir.
 * Yalnız kaynağın yazdığı nöbet saatleri içinde bulunulan eczaneler döner.
 */
final class DutyPharmacies {
    static final String URL = "https://www.nosyapi.com/apiv2/service/pharmacies-on-duty/locations";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final PlacesHttp http;
    private final JsonMapper json;
    private final Clock clock;
    private final String url, key;
    private final int dailyLimit;
    private LocalDate day;
    private int asked;

    /** @param dailyLimit günlük harcama sınırı; dolunca nöbetçi listesi alınamadı sayılır */
    DutyPharmacies(PlacesHttp http, JsonMapper json, Clock clock, String url, String key, int dailyLimit) {
        this.http = http;
        this.json = json;
        this.clock = clock;
        this.url = url;
        this.key = key;
        this.dailyLimit = dailyLimit;
    }

    List<Place> near(Spot spot) throws IOException, InterruptedException {
        var now = LocalDateTime.ofInstant(clock.instant(), CareRules.TURKEY);
        spend(now.toLocalDate());
        try {
            var reply = json.readTree(http.send(PlacesHttp.to(url + String.format(Locale.ROOT, "?latitude=%.3f&longitude=%.3f", spot.latitude(), spot.longitude()))
                    .header("X-NSYP", key).GET()));
            if (!"success".equals(reply.path("status").asString("")) || !reply.path("data").isArray()) throw new IOException("Nöbetçi listesi alınamadı");
            var places = new ArrayList<Place>();
            for (var p : reply.path("data")) {
                var from = time(p, "pharmacyDutyStart");
                var until = time(p, "pharmacyDutyEnd");
                var name = text(p, "pharmacyName");
                if (from == null || until == null || name == null || now.isBefore(from) || !now.isBefore(until) || !p.path("latitude").isNumber() || !p.path("longitude").isNumber()) continue;
                double latitude = p.path("latitude").asDouble(), longitude = p.path("longitude").asDouble();
                places.add(new Place(name, MapPlaces.phone(text(p, "phone")), text(p, "address"), null, null, CareRules.iso(until.atOffset(CareRules.TURKEY).toInstant()),
                        latitude, longitude, spot.metresTo(latitude, longitude)));
            }
            return places.stream().sorted(Places.NEAREST).limit(Places.SHOWN).toList();
        } catch (JacksonException e) {
            throw new IOException("Yanıt okunamadı");
        }
    }

    private synchronized void spend(LocalDate today) throws IOException {
        if (!today.equals(day)) {
            day = today;
            asked = 0;
        }
        if (asked >= dailyLimit) throw new IOException("Günlük sınır doldu");
        asked++;
    }

    private static LocalDateTime time(JsonNode p, String name) {
        try {
            return LocalDateTime.parse(p.path(name).asString(""), TIME);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static String text(JsonNode p, String name) {
        var value = p.path(name).asString("").strip();
        return value.isEmpty() ? null : value;
    }
}
