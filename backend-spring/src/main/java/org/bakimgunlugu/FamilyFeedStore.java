package org.bakimgunlugu;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.bakimgunlugu.TaskModel.Who;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/** Akışın kendi satırları: mesajlar, haberler ve kişilerin bildirim seçimi. Ölçüm, öğün, doz ve görev burada tutulmaz. */
@Repository
class FamilyFeedStore {
    private static final int MAX_PER_DAY = 500;

    /**
     * Yanıtın konusu: akıştaki kimliği ve günü. needs ve task, konu sonradan silinse de yanıtı görmek için gereken izinlerdir.
     * Konunun içeriği kopyalanmaz.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Topic(String id, String day, List<Permission> needs, String task) {}

    /** signal doluysa satır "ben ilgileniyorum" veya "bakabilir misiniz?" haberidir; değilse mesajdır. at milisaniyedir. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Row(String id, String day, long at, Who by, String text, Attention.Kind signal, Topic topic) {}

    /** records: elle eklenen öğün, doz ve parmak ucu ölçümü. */
    record Choice(Boolean messages, Boolean records, Boolean tasks) {
        static final Choice USUAL = new Choice(true, false, true);
    }

    private final JdbcClient db;
    private final Seal seal;
    private final JsonMapper json;

    FamilyFeedStore(JdbcClient db, Seal seal, JsonMapper json) {
        this.db = db;
        this.seal = seal;
        this.json = json;
    }

    List<Row> of(LocalDate day) {
        return db.sql("SELECT id, payload FROM sealed_feed WHERE day = :day").param("day", day(day.toString()))
                .query((row, n) -> open(row.getString("id"), row.getBytes("payload"))).list();
    }

    Optional<Row> find(String id) {
        return db.sql("SELECT payload FROM sealed_feed WHERE id = :id").param("id", id).query((row, n) -> open(id, row.getBytes("payload"))).optional();
    }

    /** Yeni satırsa true. Aynı kimlikli satırın üstüne yazılmaz. */
    boolean add(Row row) {
        var count = db.sql("SELECT COUNT(*) FROM sealed_feed WHERE day = :day").param("day", day(row.day())).query(Integer.class).single();
        if (count >= MAX_PER_DAY) throw new ResponseStatusException(HttpStatus.CONFLICT, Texts.tr("Bir güne en çok {0} mesaj yazılabilir", MAX_PER_DAY));
        return db.sql("INSERT INTO sealed_feed (id, day, payload) VALUES (:id, :day, :payload) ON CONFLICT (id) DO NOTHING")
                .param("id", row.id()).param("day", day(row.day())).param("payload", seal.close("feed/" + row.id(), json.writeValueAsBytes(row))).update() == 1;
    }

    void delete(String id) {
        db.sql("DELETE FROM sealed_feed WHERE id = :id").param("id", id).update();
    }

    Choice choice(String person) {
        var id = person(person);
        return db.sql("SELECT payload FROM sealed_feed_choice WHERE person = :id").param("id", id)
                .query((row, n) -> json.readValue(seal.open("feed-choice/" + id, row.getBytes("payload")), Choice.class)).optional().orElse(Choice.USUAL);
    }

    void saveChoice(String person, Choice choice) {
        var id = person(person);
        db.sql("INSERT INTO sealed_feed_choice (person, payload) VALUES (:id, :payload) ON CONFLICT (person) DO UPDATE SET payload = excluded.payload")
                .param("id", id).param("payload", seal.close("feed-choice/" + id, json.writeValueAsBytes(choice))).update();
    }

    static String newId() {
        return UUID.randomUUID().toString();
    }

    private Row open(String id, byte[] sealed) {
        return json.readValue(seal.open("feed/" + id, sealed), Row.class);
    }

    private String day(String day) {
        return seal.id("feed-day/" + day);
    }

    private String person(String person) {
        return seal.id("feed-choice/" + person);
    }
}
