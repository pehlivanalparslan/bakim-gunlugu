package org.bakimgunlugu;

import java.sql.Types;
import java.util.Optional;
import java.util.OptionalLong;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** Uzaktan güncelleme ayarı ve durumu. API yazar, ayrı bir süreçte de çalışabilen LivePushWorker okur. */
@Repository
class LivePushStore {
    /** Şifreli saklanan içerik. */
    record Saved(LiveSource.Login login, String person, String startToken, String channel, long startedAt, String language) {}

    record State(boolean on, String problem) {}

    private static final String ID = "live-push";
    private static final String SHARED = "live-push";

    private final JdbcClient db;
    private final Seal seal;
    private final JsonMapper json;
    private final SharedState shared;

    LivePushStore(JdbcClient db, Seal seal, JsonMapper json, SharedState shared) {
        this.db = db;
        this.seal = seal;
        this.json = json;
        this.shared = shared;
    }

    /** Ayar her değiştiğinde artar. */
    long revision() {
        return shared.current(SHARED);
    }

    Optional<Saved> load() {
        return db.sql("SELECT payload FROM live_push").query((row, n) -> json.readValue(seal.open(ID, row.getBytes("payload")), Saved.class)).optional();
    }

    State state() {
        return db.sql("SELECT problem FROM live_push").query((row, n) -> new State(true, row.getString("problem"))).optional().orElse(new State(false, null));
    }

    void save(Saved next) {
        shared.change(SHARED, previous -> {
            write(next);
            return null;
        });
    }

    /** Görevin kendi yenilediği ayar; kullanıcı bu sırada ayarı değiştirdiyse yazılmaz ve boş döner. */
    OptionalLong renew(long known, Saved next) {
        return shared.change(SHARED, previous -> {
            if (previous != known) return OptionalLong.empty();
            write(next);
            return OptionalLong.of(previous + 1);
        });
    }

    void delete() {
        shared.change(SHARED, previous -> db.sql("DELETE FROM live_push").update());
    }

    /** Null ise sorun yoktur. */
    void problem(String text) {
        db.sql("UPDATE live_push SET problem = :problem").param("problem", text, Types.VARCHAR).update();
    }

    private void write(Saved next) {
        db.sql("INSERT INTO live_push (id, payload) VALUES (1, :payload) ON CONFLICT (id) DO UPDATE SET payload = excluded.payload, problem = NULL")
                .param("payload", seal.close(ID, json.writeValueAsBytes(next))).update();
    }
}
