package org.bakimgunlugu;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** Kullanıcının şifreli saklanan ayarları. */
@Repository
class Settings {
    private static final String TARGET = "target";

    private final JdbcClient db;
    private final Seal seal;
    private final JsonMapper json;

    Settings(JdbcClient db, Seal seal, JsonMapper json) {
        this.db = db;
        this.seal = seal;
        this.json = json;
    }

    Target target() {
        return db.sql("SELECT payload FROM sealed_setting WHERE id = :id").param("id", TARGET)
                .query((row, n) -> json.readValue(seal.open(TARGET, row.getBytes("payload")), Target.class)).optional().orElse(Target.GENERAL);
    }

    void saveTarget(Target target) {
        db.sql("INSERT INTO sealed_setting (id, payload) VALUES (:id, :payload) ON CONFLICT (id) DO UPDATE SET payload = excluded.payload")
                .param("id", TARGET).param("payload", seal.close(TARGET, json.writeValueAsBytes(target))).update();
    }
}
