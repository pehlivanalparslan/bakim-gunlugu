package org.bakimgunlugu;

import static java.util.Comparator.comparing;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toList;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.bakimgunlugu.Model.Event;
import org.bakimgunlugu.Model.Source;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** Sensör ölçümlerinin şifreli deposu; her satır bir gündür. Örnek kipte sentetik geçmiş verir. */
@Repository
class Glucose {
    record Reading(Instant at, int mgDl, String source) {}

    /** Zamanlar saniyedir. */
    record Stored(long at, int mgDl, long receivedAt) {}

    /** Kaynak adına göre o günün ölçümleri. */
    record Day(String day, Map<String, List<Stored>> sources) {}

    /** Aynı günü iki kopya birden okuyup yazarsa ölçüm kaybolmasın. */
    private static final String SHARED = "glucose";
    /** Sensörler beş dakikada bir ölçer; bunun yarısından yakın iki ölçüm aynı an sayılır. */
    private static final Duration SAME_READING = Duration.ofSeconds(150);

    private final JdbcClient db;
    private final Seal seal;
    private final JsonMapper json;
    private final SharedState shared;
    private final boolean sample;

    Glucose(JdbcClient db, Seal seal, JsonMapper json, SharedState shared, Mode mode) {
        this.shared = shared;
        this.db = db;
        this.seal = seal;
        this.json = json;
        sample = !mode.personal();
    }

    /**
     * Ölçümler zamana göre eklenir, listede olmayan eski ölçüm silinmez: kaynaklar yalnız son saatleri verir ve
     * aynı ölçüm yeniden gönderilebilir.
     */
    void add(GlucoseInput input, Instant now) {
        add(input.source(), input.readings().stream().map(r -> new Reading(r.at().toInstant(), r.mgDl().intValueExact(), input.source())).toList(), now);
    }

    void add(String source, List<Reading> readings, Instant now) {
        var byDay = new TreeMap<LocalDate, List<Stored>>();
        for (var r : readings) {
            byDay.computeIfAbsent(day(r.at()), d -> new ArrayList<>()).add(new Stored(r.at().getEpochSecond(), r.mgDl(), now.getEpochSecond()));
        }
        shared.change(SHARED, previous -> {
            byDay.forEach((date, added) -> merge(date, source, added));
            return null;
        });
    }

    private void merge(LocalDate date, String source, List<Stored> added) {
        var day = load(date);
        var merged = new TreeMap<Long, Stored>();
        day.sources().getOrDefault(source, List.of()).forEach(s -> merged.put(s.at(), s));
        for (var s : added) {
            var old = merged.get(s.at());
            if (old == null || old.mgDl() != s.mgDl()) merged.put(s.at(), s);
        }
        day.sources().put(source, List.copyOf(merged.values()));
        save(day);
    }

    /** Kaynağa ve güne göre ölçüm sayısı. */
    Map<String, Map<String, Integer>> sources() {
        var result = new TreeMap<String, Map<String, Integer>>();
        for (var day : all()) day.sources().forEach((source, list) -> result.computeIfAbsent(source, s -> new TreeMap<>()).put(day.day(), list.size()));
        return result;
    }

    /** Yanlış hesaptan aktarılan ölçümler geri alınabilsin diye kaynağın bütün ölçümlerini siler. */
    void deleteSource(String source) {
        shared.change(SHARED, previous -> {
            for (var day : all()) {
                if (day.sources().remove(source) == null) continue;
                if (day.sources().isEmpty()) db.sql("DELETE FROM sealed_glucose_day WHERE id = :id").param("id", id(day.day())).update();
                else save(day);
            }
            return null;
        });
    }

    /** İki gün de dahil, zaman sırasında. Dosyadan alınmış kopyalar katılmaz. */
    List<Reading> between(LocalDate first, LocalDate last) {
        return withoutCopies(first.datesUntil(last.plusDays(1)).flatMap(date -> stored(date).stream()).toList());
    }

    /** Verilen günlerde saklanan bütün ölçümler, kopyalar da dahil. */
    List<Reading> on(Set<LocalDate> days) {
        return days.stream().flatMap(date -> stored(date).stream()).toList();
    }

    static LocalDate day(Instant at) {
        return at.atOffset(CareRules.TURKEY).toLocalDate();
    }

    private List<Reading> stored(LocalDate date) {
        var result = new ArrayList<Reading>();
        load(date).sources().forEach((source, list) -> list.forEach(s -> result.add(new Reading(Instant.ofEpochSecond(s.at()), s.mgDl(), source))));
        return result;
    }

    /**
     * Aynı sensör hem canlı hem dosyadan gelebilir. Dosyadaki ölçümün yakınında canlı ölçüm varsa canlı olan geçerlidir. Saklanırken
     * değil okunurken ayıklanır: canlı ölçümler dosyadan sonra da gelebilir, kaynak silinince ötekinin ölçümleri geri görünür.
     */
    static List<Reading> withoutCopies(List<Reading> readings) {
        var bySource = readings.stream().collect(groupingBy(Reading::source, TreeMap::new, toList()));
        var result = new ArrayList<Reading>();
        var taken = new TreeSet<Instant>();
        bySource.forEach((source, list) -> {
            if (!ImportFile.SOURCES.contains(source)) result.addAll(list);
        });
        result.forEach(r -> taken.add(r.at()));
        for (var source : ImportFile.SOURCES) {
            var kept = bySource.getOrDefault(source, List.of()).stream().filter(r -> !isNear(taken, r.at())).toList();
            result.addAll(kept);
            kept.forEach(r -> taken.add(r.at()));
        }
        result.sort(comparing(Reading::at).thenComparing(Reading::source));
        return result;
    }

    static boolean isNear(TreeSet<Instant> taken, Instant at) {
        var next = taken.ceiling(at.minus(SAME_READING));
        return next != null && !next.isAfter(at.plus(SAME_READING));
    }

    /** Günlük ekranında sensör kaydı olarak görünür. */
    List<Event> eventsOf(LocalDate date) {
        var shown = new HashSet<>(withoutCopies(stored(date)));
        var result = new ArrayList<Event>();
        load(date).sources().forEach((source, list) -> list.stream().filter(s -> shown.contains(new Reading(Instant.ofEpochSecond(s.at()), s.mgDl(), source))).forEach(s -> result.add(new Event("sensor", "glucose-" + source + "-" + s.at(),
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
