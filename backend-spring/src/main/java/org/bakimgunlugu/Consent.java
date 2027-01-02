package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Sunucuyu işleten kişi günlüğün sahibi değilse: sahibi aydınlatma metnini okuyup açık rıza verene kadar hiçbir kayıt alınmaz ve
 * gösterilmez (AccessRules). Rıza geri alınınca da öyledir. Metin web'dedir (Privacy.tsx).
 */
@RestController
@RequestMapping("/api/v1/consent")
class Consent {
    /** Metnin sürümü. Metin değişince artırılır; herkesten yeniden istenir. */
    static final String TEXTS = "taslak-2026-12-28-1";

    record Given(String version, String at) {}

    /** health: sağlık verisinin işlenmesi. abroad: verinin yurt dışında saklanması. entitled: veri kendisinin veya velisi olduğu çocuğun. */
    record Request(String version, boolean health, boolean abroad, boolean entitled) {}

    /** givenAt: geçerli rızanın zamanı; verilmediyse veya metin değiştiyse yoktur. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record View(String version, String controller, String place, String givenAt) {}

    private final boolean needed;
    private final String controller;
    private final String place;
    private final Settings settings;
    private final LivePushStore livePush;
    private final Clock clock;

    Consent(Mode mode, Settings settings, LivePushStore livePush, Clock clock, @Value("${diary.consent}") boolean needed,
            @Value("${diary.controller}") String controller, @Value("${diary.place}") String place) {
        this.needed = needed && mode.personal();
        this.settings = settings;
        this.livePush = livePush;
        this.clock = clock;
        this.controller = controller.strip();
        this.place = place.strip();
        // Kimin sakladığı ve nerede durduğu yazmayan aydınlatma metni geçersizdir.
        if (this.needed && (this.controller.isEmpty() || this.place.isEmpty())) {
            throw new IllegalStateException("Aydınlatma metni için diary.controller (ad ve başvuru adresi) ve diary.place (verinin durduğu yer) verilmeli. "
                    + "Günlüğü yalnız kendi aileniz kullanıyorsa diary.consent=false yapın");
        }
    }

    /** Metin gerekmiyorsa her değer geçer. */
    boolean isCurrentNotice(String version) {
        return !needed || TEXTS.equals(version);
    }

    /** Rıza istenmiyorsa null. */
    View view(boolean signedIn) {
        return needed ? new View(TEXTS, controller, place, signedIn ? givenAt() : null) : null;
    }

    /** Her istekte veritabanından okunur; geri alma bütün kopyalarda ilk istekte geçerlidir. */
    boolean missing() {
        return needed && givenAt() == null;
    }

    private String givenAt() {
        return settings.consent().filter(c -> c.version().equals(TEXTS)).map(Given::at).orElse(null);
    }

    // AccessRules'ta yazmadığı için yalnız günlük sahibi.

    @PutMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void give(@RequestBody Request input) {
        if (!needed) throw new ResponseStatusException(HttpStatus.NOT_FOUND, tr("Bu günlükte onay istenmiyor"));
        if (!TEXTS.equals(input.version())) throw new ResponseStatusException(HttpStatus.CONFLICT, tr("Metin değişti; sayfayı yenileyip yeniden okuyun"));
        if (!input.health() || !input.abroad() || !input.entitled()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, tr("Her onay ayrı ayrı verilmeli"));
        settings.saveConsent(new Given(TEXTS, CareRules.iso(clock.instant().truncatedTo(ChronoUnit.SECONDS))));
    }

    /** Kayıtlar durur ama kimse göremez ve yenisi alınmaz; silinmesini günlük sahibi, sunucuyu işleten kişiden ister. */
    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void withdraw() {
        if (!needed) throw new ResponseStatusException(HttpStatus.NOT_FOUND, tr("Bu günlükte onay istenmiyor"));
        settings.deleteConsent();
        // Arka plandaki görev kaynağı okumayı bıraksın.
        livePush.delete();
    }
}
