package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.trKey;
import static org.bakimgunlugu.Texts.trOf;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.io.IOException;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Randevu alınabilen doktor, hemşire ve diyetisyenler. Bugün yalnız uydurma örnekler vardır (contract/sample-professionals.json) ve bölüm
 * kapalı gelir. Gerçek uzman eklemenin bir yolu bilerek yoktur; nedeni README "Uzman görüşmesi" başlığındadır.
 */
@Component
class Professionals {
    static final String ONLINE = "online", IN_PERSON = "inPerson";
    static final Map<String, String> KINDS = new LinkedHashMap<>();
    /** En geç bu kadar önce randevu alınır; sayfa açık kalmışken geçen saat seçilmesin. */
    static final Duration NOTICE = Duration.ofHours(1);
    private static final int DAYS = 14;

    static {
        KINDS.put("doctor", trKey("Doktor"));
        KINDS.put("nurse", trKey("Hemşire"));
        KINDS.put("dietitian", trKey("Diyetisyen"));
    }

    record Text(String tr, String en) {
        String shown() {
            return Texts.language().equals("tr") || en == null ? tr : en;
        }
    }

    record Institution(Text name, Text address, String phone) {}

    /** Türkiye saatiyle, haftanın bir günündeki çalışma aralığı. */
    record Hours(DayOfWeek day, LocalTime from, LocalTime to) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Professional(String id, String kind, Text name, Text specialty, Text about, List<String> languages, List<String> visits, int minutes, Institution institution, List<Hours> weekly) {
        /** Randevuyla birlikte saklanan biçim: uzman listeden çıksa da randevunun kiminle olduğu okunur. */
        Professional kept() {
            return new Professional(id, kind, name, specialty, null, null, null, minutes, institution, null);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record InstitutionView(String name, String address, String phone) {}

    /** slots: boş saatlerin başlangıcı; randevunun içindeki uzmanda yoktur. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record View(String id, String kind, String kindName, String name, String specialty, String about, List<String> languages, List<String> visits, int minutes, InstitutionView institution, List<String> slots) {
        static View of(Professional p, List<Instant> slots) {
            var at = p.institution();
            return new View(p.id(), p.kind(), trOf(KINDS.get(p.kind())), p.name().shown(), p.specialty().shown(), p.about() == null ? null : p.about().shown(), p.languages(), p.visits(), p.minutes(),
                    at == null ? null : new InstitutionView(at.name().shown(), at.address().shown(), at.phone()), slots == null ? null : slots.stream().map(CareRules::iso).toList());
        }
    }

    private final List<Professional> all;

    Professionals(@Value("${appointments.mode}") String mode, JsonMapper json) throws IOException {
        if (!List.of("off", "sample").contains(mode)) {
            throw new IllegalStateException("appointments.mode yalnız off veya sample olabilir. Gerçek uzmanla görüşme için Sağlık Bakanlığından uzaktan sağlık hizmeti izni olan bir "
                    + "sağlık tesisiyle anlaşma, Bakanlığa tescilli bir görüşme yazılımı ve hukukçu onaylı metinler gerekir (README, Uzman görüşmesi)");
        }
        if (mode.equals("off")) {
            all = List.of();
            return;
        }
        try (var in = new ClassPathResource("sample-professionals.json").getInputStream()) {
            all = List.of(json.readValue(in, Professional[].class));
        }
    }

    boolean enabled() {
        return !all.isEmpty();
    }

    List<Professional> offering(String visit) {
        return all.stream().filter(p -> p.visits().contains(visit)).toList();
    }

    Optional<Professional> find(String id) {
        return all.stream().filter(p -> p.id().equals(id)).findFirst();
    }

    /** Çalışma saatlerindeki bütün başlangıçlar; dolu olanlar da içindedir. */
    static List<Instant> slots(Professional p, Instant now) {
        var today = now.atOffset(CareRules.TURKEY).toLocalDate();
        var length = Duration.ofMinutes(p.minutes());
        var slots = new ArrayList<Instant>();
        for (var i = 0; i < DAYS; i++) {
            var day = today.plusDays(i);
            for (var hours : p.weekly()) {
                if (hours.day() != day.getDayOfWeek()) continue;
                var end = day.atTime(hours.to()).toInstant(CareRules.TURKEY);
                for (var at = day.atTime(hours.from()).toInstant(CareRules.TURKEY); !at.plus(length).isAfter(end); at = at.plus(length)) {
                    if (!at.isBefore(now.plus(NOTICE))) slots.add(at);
                }
            }
        }
        return slots;
    }
}
