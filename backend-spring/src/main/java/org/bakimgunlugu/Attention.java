package org.bakimgunlugu;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonValue;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Şekeri izleyen kişilerin birbirine haberi: "ben ilgileniyorum" veya "bakabilir misiniz?". Şeker verildiği anlamına gelmez,
 * kimsenin uyarısını susturmaz. Yalnız en son haber geçerlidir ve kısa sürede kendiliğinden biter.
 */
@Component
class Attention {
    static final Duration LIFE = Duration.ofMinutes(30);
    /** Yeniden denenen istek ve art arda dokunma, diğerlerine ikinci kez bildirim göndermesin. */
    private static final Duration SAME = Duration.ofMinutes(1);

    enum Kind {
        HANDLING, HELP;

        @JsonValue
        String code() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    private record Stored(String id, Kind kind, String personId, String person, long at) {}

    /** mine: haberi, isteği yapan kişi verdi. */
    record Signal(String id, Kind kind, String person, boolean mine, String at, String until) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record View(String now, Signal signal) {}

    private final JdbcClient db;
    private final Seal seal;
    private final JsonMapper json;
    private final Clock clock;

    Attention(JdbcClient db, Seal seal, JsonMapper json, Clock clock) {
        this.db = db;
        this.seal = seal;
        this.json = json;
        this.clock = clock;
    }

    View view(Person viewer) {
        return new View(CareRules.iso(clock.instant()), last().map(s -> {
            var at = Instant.ofEpochMilli(s.at());
            return new Signal(s.id(), s.kind(), s.person(), s.personId().equals(viewer.id()), CareRules.iso(at), CareRules.iso(at.plus(LIFE)));
        }).orElse(null));
    }

    /** Yeni bir haberse true. */
    boolean tell(Person person, Kind kind) {
        var now = clock.instant();
        var again = last().filter(s -> s.kind() == kind && s.personId().equals(person.id()) && s.at() > now.minus(SAME).toEpochMilli());
        if (again.isPresent()) return false;
        var next = new Stored(UUID.randomUUID().toString(), kind, person.id(), person.name(), now.toEpochMilli());
        db.sql("INSERT INTO sealed_attention (id, expires, payload) VALUES (1, :expires, :payload) "
                        + "ON CONFLICT (id) DO UPDATE SET expires = excluded.expires, payload = excluded.payload")
                .param("expires", now.plus(LIFE).toEpochMilli()).param("payload", seal.close("attention", json.writeValueAsBytes(next))).update();
        return true;
    }

    /** Kişi yalnız kendi haberini geri alır. */
    void withdraw(Person person) {
        last().filter(s -> s.personId().equals(person.id())).ifPresent(s -> db.sql("DELETE FROM sealed_attention WHERE id = 1").update());
    }

    private Optional<Stored> last() {
        return db.sql("SELECT payload FROM sealed_attention WHERE expires > :now").param("now", clock.millis())
                .query((row, n) -> json.readValue(seal.open("attention", row.getBytes("payload")), Stored.class)).optional();
    }
}
