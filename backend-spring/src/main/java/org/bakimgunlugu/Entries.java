package org.bakimgunlugu;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import org.bakimgunlugu.Model.Event;
import org.bakimgunlugu.Model.Source;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Kullanıcının elle girdiği kayıtların veritabanı. */
@Repository
class Entries {
    private static final Source SOURCE = new Source("manual", "Elle giriş");

    private final JdbcClient db;

    Entries(JdbcClient db) {
        this.db = db;
    }

    List<Event> all() {
        return db.sql("SELECT * FROM entry ORDER BY effective_at, id").query((row, n) -> event(row)).list();
    }

    /** Aynı kimlik yeniden gelirse kayıt düzeltilir; ilk ulaşma zamanı korunur. */
    void save(UUID id, EntryInput entry, Instant now) {
        db.sql("""
                INSERT INTO entry (id, type, effective_at, received_at, glucose_mg_dl, meal_name, carbs_g, units)
                VALUES (:id, :type, :effectiveAt, :receivedAt, :glucose, :mealName, :carbs, :units)
                ON CONFLICT (id) DO UPDATE SET type = excluded.type, effective_at = excluded.effective_at,
                    glucose_mg_dl = excluded.glucose_mg_dl, meal_name = excluded.meal_name,
                    carbs_g = excluded.carbs_g, units = excluded.units
                """)
                .param("id", id.toString())
                .param("type", entry.type())
                .param("effectiveAt", iso(entry.effectiveAt().toInstant()))
                .param("receivedAt", iso(now))
                .param("glucose", entry.glucoseMgDl() == null ? null : entry.glucoseMgDl().intValueExact())
                .param("mealName", entry.mealName() == null ? null : entry.mealName().strip())
                .param("carbs", number(entry.carbsG()))
                .param("units", number(entry.units()))
                .update();
    }

    void delete(UUID id) {
        db.sql("DELETE FROM entry WHERE id = :id").param("id", id.toString()).update();
    }

    private static Double number(BigDecimal value) {
        return value == null ? null : value.doubleValue();
    }

    private static String iso(Instant time) {
        return DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(time.atOffset(CareRules.TURKEY));
    }

    private static Event event(ResultSet row) throws SQLException {
        var id = row.getString("id");
        var type = row.getString("type");
        var insulin = "insulin".equals(type);
        var glucose = row.getInt("glucose_mg_dl");
        var unit = insulin ? "U" : "meal".equals(type) ? "g" : "mg/dL";
        return new Event(type, id, id, SOURCE, row.getString("effective_at"), row.getString("received_at"), "verified", unit,
                "fingerstick".equals(type) ? glucose : null, row.getString("meal_name"), real(row, "carbs_g"),
                insulin ? "bolus" : null, insulin ? "completed" : null, null, real(row, "units"), null,
                null, null, null, null, null, null, null, null, null, true);
    }

    /** Boş alan sıfır olarak okunmaz. */
    private static Double real(ResultSet row, String column) throws SQLException {
        var value = row.getDouble(column);
        return row.wasNull() ? null : value;
    }
}
