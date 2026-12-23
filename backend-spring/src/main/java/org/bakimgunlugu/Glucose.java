package org.bakimgunlugu;

import static java.util.Comparator.comparing;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.bakimgunlugu.Model.Event;
import org.bakimgunlugu.Model.Source;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Sensör ölçümlerinin şifreli deposu; her satır bir gündür. Örnek kipte sentetik geçmiş verir. */
@Repository
class Glucose {
    record Reading(Instant at, int mgDl, String source) {}

    /** Zamanlar saniyedir. */
    record Stored(long at, int mgDl, long receivedAt) {}

    /** Kaynak adına göre o günün ölçümleri. */
    record Day(String day, Map<String, List<Stored>> sources) {}

    private final JdbcClient db;
    private final Seal seal;
    private final JsonMapper json;
    private final TransactionTemplate transaction;
    private final boolean sample;

    Glucose(JdbcClient db, Seal seal, JsonMapper json, TransactionTemplate transaction, Mode mode) {
        this.transaction = transaction;
        this.db = db;
        this.seal = seal;
        this.json = json;
        sample = !mode.personal();
    }

    /**
     * Ölçümler zamana göre eklenir, listede olmayan eski ölçüm silinmez: kaynaklar yalnız son saatleri verir ve
     * aynı ölçüm yeniden gönderilebilir.
     */
    synchronized void add(GlucoseInput input, Instant now) {
        var byDay = new TreeMap<LocalDate, List<Stored>>();
        for (var r : input.readings()) {
            var at = r.at().toInstant();
            byDay.computeIfAbsent(at.atOffset(CareRules.TURKEY).toLocalDate(), d -> new ArrayList<>())
                    .add(new Stored(at.getEpochSecond(), r.mgDl().intValueExact(), now.getEpochSecond()));
        }
        transaction.executeWithoutResult(t -> byDay.forEach((date, added) -> {
            var day = load(date);
            var merged = new TreeMap<Long, Stored>();
            day.sources().getOrDefault(input.source(), List.of()).forEach(s -> merged.put(s.at(), s));
            for (var s : added) {
                var old = merged.get(s.at());
                if (old == null || old.mgDl() != s.mgDl()) merged.put(s.at(), s);
            }
            day.sources().put(input.source(), List.copyOf(merged.values()));
            save(day);
        }));
    }

    /** Yanlış hesaptan aktarılan ölçümler geri alınabilsin diye kaynağın bütün ölçümlerini siler. */
    synchronized void deleteSource(String source) {
        transaction.executeWithoutResult(t -> {
            for (var day : all()) {
                if (day.sources().remove(source) == null) continue;
                if (day.sources().isEmpty()) db.sql("DELETE FROM sealed_glucose_day WHERE id = :id").param("id", id(day.day())).update();
                else save(day);
            }
        });
    }

    /** İki gün de dahil, zaman sırasında. */
    List<Reading> between(LocalDate first, LocalDate last) {
        var result = new ArrayList<Reading>();
        for (var date = first; !date.isAfter(last); date = date.plusDays(1)) {
            load(date).sources().forEach((source, list) ->
                    list.forEach(s -> result.add(new Reading(Instant.ofEpochSecond(s.at()), s.mgDl(), source))));
        }
        result.sort(comparing(Reading::at).thenComparing(Reading::source));
        return result;
    }

    /** Günlük ekranında sensör kaydı olarak görünür. */
    List<Event> eventsOf(LocalDate date) {
        var result = new ArrayList<Event>();
        load(date).sources().forEach((source, list) -> list.forEach(s -> result.add(new Event("sensor", "glucose-" + source + "-" + s.at(),
                String.valueOf(s.at()), new Source("sensor", source), CareRules.iso(Instant.ofEpochSecond(s.at())),
                CareRules.iso(Instant.ofEpochSecond(s.receivedAt())), "verified", "mg/dL", s.mgDl(), null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null))));
        return result;
    }

    private Day load(LocalDate date) {
        if (sample) return SampleGlucose.day(date);
        var id = id(date.toString());
        return db.sql("SELECT payload FROM sealed_glucose_day WHERE id = :id").param("id", id)
                .query((row, n) -> open(id, row.getBytes("payload"))).optional().orElseGet(() -> new Day(date.toString(), new TreeMap<>()));
    }

    private List<Day> all() {
        return db.sql("SELECT id, payload FROM sealed_glucose_day").query((row, n) -> open(row.getString("id"), row.getBytes("payload"))).list();
    }

    private void save(Day day) {
        var id = id(day.day());
        db.sql("INSERT INTO sealed_glucose_day (id, payload) VALUES (:id, :payload) ON CONFLICT (id) DO UPDATE SET payload = excluded.payload")
                .param("id", id).param("payload", seal.close(id, json.writeValueAsBytes(day))).update();
    }

    private Day open(String id, byte[] sealed) {
        var day = json.readValue(seal.open(id, sealed), Day.class);
        return new Day(day.day(), new TreeMap<>(day.sources()));
    }

    private String id(String day) {
        return seal.id("glucose/" + day);
    }
}
