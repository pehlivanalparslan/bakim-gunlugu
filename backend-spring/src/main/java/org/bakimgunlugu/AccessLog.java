package org.bakimgunlugu;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Kim, hangi bölüme baktı veya neyi değiştirdi. Teknik günlükten ayrıdır, şifrelidir ve değer içermez.
 * Aynı kişinin aynı bölüme aynı saat içindeki tekrarları tek satırdır.
 */
@Component
class AccessLog {
    static final int KEEP_DAYS = 90;
    private static final int SHOWN = 200;
    private static final int REMEMBERED = 10_000;

    record Line(String at, String person, String text) {}

    private final JdbcClient db;
    private final Seal seal;
    private final JsonMapper json;
    private final Clock clock;
    /** Bu saatte yazılmış satırlar; her istekte veritabanına yazılmasın. */
    private final Set<String> written = ConcurrentHashMap.newKeySet();

    AccessLog(JdbcClient db, Seal seal, JsonMapper json, Clock clock) {
        this.db = db;
        this.seal = seal;
        this.json = json;
        this.clock = clock;
    }

    void visited(Person person, String area, boolean change) {
        var now = clock.instant();
        var text = area + (change ? ": değişiklik yaptı" : ": görüntüledi");
        var id = seal.id("access/" + person.id() + "/" + text + "/" + now.truncatedTo(ChronoUnit.HOURS));
        if (written.contains(id)) return;
        write(id, now, person.name(), text);
        if (written.size() > REMEMBERED) written.clear();
        written.add(id);
    }

    void event(Person person, String text) {
        write(UUID.randomUUID().toString(), clock.instant(), person.name(), text);
    }

    private void write(String id, Instant now, String person, String text) {
        db.sql("DELETE FROM sealed_access WHERE expires < :now").param("now", now.toEpochMilli()).update();
        var line = new Line(CareRules.iso(now.truncatedTo(ChronoUnit.SECONDS)), person, text);
        db.sql("INSERT INTO sealed_access (id, expires, payload) VALUES (:id, :expires, :payload) ON CONFLICT (id) DO NOTHING")
                .param("id", id).param("expires", now.plus(Duration.ofDays(KEEP_DAYS)).toEpochMilli())
                .param("payload", seal.close("access/" + id, json.writeValueAsBytes(line))).update();
    }

    List<Line> latest() {
        return db.sql("SELECT id, payload FROM sealed_access WHERE expires >= :now ORDER BY expires DESC LIMIT " + SHOWN)
                .param("now", clock.instant().toEpochMilli())
                .query((row, n) -> json.readValue(seal.open("access/" + row.getString("id"), row.getBytes("payload")), Line.class)).list().stream()
                .sorted(Comparator.comparing((Line l) -> CareRules.instant(l.at())).reversed()).toList();
    }
}
