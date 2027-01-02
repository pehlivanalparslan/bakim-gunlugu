package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.trKey;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.bakimgunlugu.Model.Event;
import org.bakimgunlugu.Model.Source;
import org.bakimgunlugu.TaskModel.Who;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** Kullanıcının elle girdiği kayıtların şifreli veritabanı. */
@Repository
class Entries {
    /** Çevrilmez: kayıtlar bellekte bütün dillere ortaktır ve ad, ayrı doz onayında kaydın kimliğine girer. */
    private static final Source SOURCE = new Source("manual", trKey("Elle giriş"));

    /** Şifrelenen içerik. Boş alan yazılmaz; okununca sıfır olmaz. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Payload(String type, String effectiveAt, String receivedAt, Integer glucoseMgDl, String mealName, BigDecimal carbsG, BigDecimal units, String delivery, Who by) {}

    private final JdbcClient db;
    private final Seal seal;
    private final JsonMapper json;

    Entries(JdbcClient db, Seal seal, JsonMapper json) {
        this.db = db;
        this.seal = seal;
        this.json = json;
    }

    List<Event> all() {
        return db.sql("SELECT id, payload FROM sealed_entry ORDER BY id")
                .query((row, n) -> event(row.getString("id"), open(row.getString("id"), row.getBytes("payload")))).list();
    }

    /** Aynı kimlik yeniden gelirse kayıt düzeltilir; ilk ulaşma zamanı ve ilk ekleyen korunur. */
    void save(UUID uuid, EntryInput entry, Instant now, Who by) {
        var id = uuid.toString();
        var old = find(id);
        var receivedAt = old.map(Payload::receivedAt).orElse(CareRules.iso(now));
        var payload = new Payload(entry.type(), CareRules.iso(entry.effectiveAt().toInstant()), receivedAt,
                entry.glucoseMgDl() == null ? null : entry.glucoseMgDl().intValueExact(),
                entry.mealName() == null ? null : entry.mealName().strip(), entry.carbsG(), entry.units(), entry.delivery(), old.isPresent() ? old.get().by() : by);
        db.sql("INSERT INTO sealed_entry (id, payload) VALUES (:id, :payload) ON CONFLICT (id) DO UPDATE SET payload = excluded.payload")
                .param("id", id).param("payload", seal.close(id, json.writeValueAsBytes(payload))).update();
    }

    void delete(UUID id) {
        db.sql("DELETE FROM sealed_entry WHERE id = :id").param("id", id.toString()).update();
    }

    boolean isMeal(UUID id) {
        return find(id.toString()).filter(p -> "meal".equals(p.type())).isPresent();
    }

    private Optional<Payload> find(String id) {
        return db.sql("SELECT payload FROM sealed_entry WHERE id = :id").param("id", id).query((row, n) -> open(id, row.getBytes("payload"))).optional();
    }

    private Payload open(String id, byte[] sealed) {
        return json.readValue(seal.open(id, sealed), Payload.class);
    }

    private static Event event(String id, Payload p) {
        var insulin = "insulin".equals(p.type());
        var unit = insulin ? "U" : "meal".equals(p.type()) ? "g" : "mg/dL";
        return new Event(p.type(), id, id, SOURCE, p.effectiveAt(), p.receivedAt(), "verified", unit,
                p.glucoseMgDl(), p.mealName(), number(p.carbsG()),
                insulin ? p.delivery() == null ? "bolus" : p.delivery() : null, insulin ? "completed" : null, null, number(p.units()), null,
                null, null, null, null, null, null, null, null, null, true, p.receivedAt(), p.by());
    }

    private static Double number(BigDecimal value) {
        return value == null ? null : value.doubleValue();
    }
}
