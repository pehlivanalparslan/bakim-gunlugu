package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;
import static org.bakimgunlugu.Texts.trKey;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.bakimgunlugu.SignInGuard.Counter;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Televizyon ve gece ekranları. Ekran bir kişi değildir, oturum açmaz: elindeki anahtar yalnız ScreenController'daki şeker
 * görünümünü açar. Günlük sahibi istediği an kaldırır; süre dolunca kendiliğinden biter.
 */
@Component
class Screens {
    private static final String SHARED = "screens";
    private static final int CODE = 8;
    /** Sunucuda çok günlük varken kod hepsinde aranır; bir günlüğün deneme sınırı öteki aileleri kilitlemesin diye sınır yerine uzun kod vardır. */
    private static final int LONG_CODE = 12;
    private static final int TOKEN = 40;
    private static final int MAX_NAME = 40;
    private static final int MAX_SCREENS = 20;
    static final Duration PAIRING = Duration.ofMinutes(10);
    static final Duration LIFE = Duration.ofDays(180);

    private static final Supplier<String> WRONG_CODE = () -> tr("Ekran kodu yanlış, kullanılmış veya süresi dolmuş");

    private record Stored(String name) {}

    private record Row(String id, String name, boolean paired, long expires) {}

    /** paired: false ise kod henüz yazılmadı. until: kodun veya eşlemenin bitişi. */
    record View(String id, String name, boolean paired, String until) {}

    record Code(String id, String code, String validUntil) {}

    private final JdbcClient db;
    private final Seal seal;
    private final JsonMapper json;
    private final SharedState shared;
    private final SignInGuard guard;
    private final Members members;
    private final AccessLog log;
    private final CurrentDiary current;
    private final Clock clock;

    Screens(JdbcClient db, Seal seal, JsonMapper json, SharedState shared, SignInGuard guard, Members members, AccessLog log, CurrentDiary current, Clock clock) {
        this.db = db;
        this.seal = seal;
        this.json = json;
        this.shared = shared;
        this.guard = guard;
        this.members = members;
        this.log = log;
        this.current = current;
        this.clock = clock;
    }

    List<View> list() {
        return rows().stream().sorted(Comparator.comparing(Row::name).thenComparing(Row::id))
                .map(r -> new View(r.id(), r.name(), r.paired(), CareRules.iso(Instant.ofEpochMilli(r.expires())))).toList();
    }

    /** Kod yalnız bu yanıtta görünür; sunucu özetini saklar. */
    Code add(Person owner, String name) {
        if (name == null || name.isBlank() || name.strip().length() > MAX_NAME) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, tr("Ad 1 ile 40 karakter arasında olmalı"));
        }
        var id = UUID.randomUUID().toString();
        var code = SignInGuard.newCode(current.many() ? LONG_CODE : CODE);
        var until = clock.instant().plus(PAIRING);
        return shared.change(SHARED, previous -> {
            db.sql("DELETE FROM sealed_screen WHERE expires <= :now").param("now", clock.millis()).update();
            if (rows().size() >= MAX_SCREENS) throw new ResponseStatusException(HttpStatus.CONFLICT, tr("En çok {0} ekran eklenebilir", MAX_SCREENS));
            db.sql("INSERT INTO sealed_screen (id, code, expires, payload) VALUES (:id, :code, :expires, :payload)")
                    .param("id", id).param("code", codeId(code)).param("expires", until.toEpochMilli())
                    .param("payload", seal.close("screen/" + id, json.writeValueAsBytes(new Stored(name.strip())))).update();
            log.event(owner, trKey("{0} ekranı eklendi"), name.strip());
            return new Code(id, code.replaceAll("(.{4})(?!$)", "$1-"), CareRules.iso(until));
        });
    }

    void remove(Person owner, UUID id) {
        shared.change(SHARED, previous -> {
            var row = rows().stream().filter(r -> r.id().equals(id.toString())).findFirst();
            row.ifPresent(r -> {
                db.sql("DELETE FROM sealed_screen WHERE id = :id").param("id", r.id()).update();
                log.event(owner, trKey("{0} ekranı kaldırıldı"), r.name());
            });
            return null;
        });
    }

    /** Kodu bir kez kullanır ve ekranın saklayacağı anahtarı döndürür. */
    String pair(String code) {
        var now = clock.instant();
        var token = SignInGuard.newCode(TOKEN);
        guard.check(Counter.SCREENS, () -> db.sql("UPDATE sealed_screen SET code = NULL, token = :token, expires = :until WHERE code = :code AND expires > :now")
                .param("token", tokenId(token)).param("until", now.plus(LIFE).toEpochMilli()).param("code", codeId(code)).param("now", now.toEpochMilli())
                .update() == 1, WRONG_CODE.get());
        find(token).ifPresent(r -> log.event(members.owner(), trKey("{0} ekranı bağlandı"), r.name()));
        return token;
    }

    static ResponseStatusException wrongCode() {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, WRONG_CODE.get());
    }

    boolean known(String token) {
        return find(token).isPresent();
    }

    /** Ekranın kendi üzerinden kapatılması. */
    void leave(String token) {
        find(token).ifPresent(r -> remove(members.owner(), UUID.fromString(r.id())));
    }

    private Optional<Row> find(String token) {
        if (token == null) return Optional.empty();
        return db.sql("SELECT id, token, expires, payload FROM sealed_screen WHERE token = :token AND expires > :now")
                .param("token", tokenId(token)).param("now", clock.millis()).query((r, n) -> row(r.getString("id"), r.getString("token"), r.getLong("expires"), r.getBytes("payload"))).optional();
    }

    private List<Row> rows() {
        return db.sql("SELECT id, token, expires, payload FROM sealed_screen WHERE expires > :now").param("now", clock.millis())
                .query((r, n) -> row(r.getString("id"), r.getString("token"), r.getLong("expires"), r.getBytes("payload"))).list();
    }

    private Row row(String id, String token, long expires, byte[] payload) {
        return new Row(id, json.readValue(seal.open("screen/" + id, payload), Stored.class).name(), token != null, expires);
    }

    private String codeId(String code) {
        return seal.id("screen-code/" + plain(code));
    }

    static String plain(String code) {
        return code == null ? "" : code.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
    }

    private String tokenId(String token) {
        return seal.id("screen-token/" + token);
    }
}
