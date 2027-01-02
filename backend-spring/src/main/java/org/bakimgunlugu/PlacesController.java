package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Yakındaki hastane ve eczaneler. Konum istek gövdesinde gelir (adres satırı kayıtlara geçebilir), saklanmaz ve kimin aradığı yazılmaz.
 * Acil numaralar burada değil, uygulamaların içindedir (contract/emergency-numbers.json): internet olmadan da görünmelidir.
 */
@RestController
class PlacesController {
    enum Service { none, test, live }
    enum DutyService { none, nosyapi }

    /** off: nöbetçi kaynağı bağlı değil; failed: yanıt vermedi; listed: places nöbetçi listesidir. */
    enum Duty { off, failed, listed }

    record Search(Places.Kind kind, Double latitude, Double longitude) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record PlacesView(boolean test, String country, Duty duty, List<Places.Place> places) {}

    private final Places places;
    private final DutyPharmacies pharmacies;
    private final Service service;

    PlacesController(@Value("${places.service}") Service service, @Value("${places.overpass-url}") String overpass, @Value("${places.duty-service}") DutyService duty,
            @Value("${places.duty-key}") String dutyKey, @Value("${places.duty-url:" + DutyPharmacies.URL + "}") String dutyUrl, @Value("${places.duty-daily-limit}") int dutyLimit, Mode mode, JsonMapper json) {
        if (service == Service.test && mode.personal()) throw new IllegalStateException("places.service=test yalnız örnek kipte kullanılır");
        if (duty != DutyService.none && dutyKey.isBlank()) throw new IllegalStateException("places.duty-key boş");
        var http = new PlacesHttp(Duration.ofSeconds(12));
        this.service = service;
        this.places = switch (service) {
            case none -> null;
            case test -> new TestPlaces();
            case live -> new MapPlaces(http, json, overpass.strip());
        };
        this.pharmacies = service == Service.live && duty != DutyService.none ? new DutyPharmacies(http, json, Clock.systemUTC(), dutyUrl, dutyKey.strip(), dutyLimit) : null;
    }

    @PostMapping("/api/v1/places")
    PlacesView search(@RequestBody Search search) throws InterruptedException {
        if (search.kind() == null || !within(search.latitude(), 90) || !within(search.longitude(), 180)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, tr("Konum okunamadı"));
        if (places == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, tr("Yakındakileri arama bu sunucuda kapalı"));
        var spot = Places.Spot.rounded(search.latitude(), search.longitude());
        Places.Found found = null;
        try {
            found = places.near(search.kind(), spot);
        } catch (IOException e) {
            LoggerFactory.getLogger(PlacesController.class).warn("Yakındaki yerler alınamadı: {}", e.getMessage());
        }
        var country = found == null ? null : found.country();
        var duty = Duty.off;
        // Karşı kıyıdaki Türk eczanesi Yunan adasındakine gösterilmez; ülke bilinmiyorsa konuma bakılır.
        if (search.kind() == Places.Kind.pharmacy && pharmacies != null && (country == null ? maybeTurkey(spot) : country.equals("TR"))) {
            try {
                var open = pharmacies.near(spot);
                if (!open.isEmpty()) return new PlacesView(false, country, Duty.listed, open);
            } catch (IOException e) {
                LoggerFactory.getLogger(PlacesController.class).warn("Nöbetçi eczaneler alınamadı: {}", e.getMessage());
            }
            // Boş liste de "nöbetçi yok" demek değildir.
            duty = Duty.failed;
        }
        if (found == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, tr("Arama servisi yanıt vermedi"));
        return new PlacesView(service == Service.test, country, duty, found.places());
    }

    private static boolean within(Double value, int limit) {
        return value != null && Math.abs(value) <= limit;
    }

    /** Yurt dışındaki arama için ücretli servise sorulmaz ve konum gönderilmez. */
    private static boolean maybeTurkey(Places.Spot spot) {
        return spot.latitude() > 35.7 && spot.latitude() < 42.2 && spot.longitude() > 25.6 && spot.longitude() < 44.9;
    }
}
