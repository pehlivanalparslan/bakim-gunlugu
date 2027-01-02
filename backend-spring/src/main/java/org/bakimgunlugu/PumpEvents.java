package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import org.bakimgunlugu.Model.Event;
import org.bakimgunlugu.Model.Source;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/** Pompa ve Loop kayıtlarının şifreli veritabanı. Her satır bir kaynağın bir günüdür. */
@DiaryScoped
@Repository
class PumpEvents {
    /** Loop bolusu verilmeye başlarken istenen miktarla yazar, bitince düzeltir. Bu süre dolmadan okunan miktar kesin sayılmaz. */
    private static final Duration SETTLED_AFTER = Duration.ofMinutes(15);
    /** Bundan geride kalan kaynağın son dozları bilinmiyor sayılır; daha uzun süre yazmayan kaynak bırakılmıştır. */
    private static final Duration LATE = Duration.ofMinutes(15), IN_USE = Duration.ofDays(3);

    /** İstemcinin gönderdiği aralık; kaynağın o aralıktaki eski kayıtlarının yerine geçer. */
    record Batch(Source source, OffsetDateTime from, OffsetDateTime to, List<Item> events) {
        private static final Duration MAX_LENGTH = Duration.ofDays(8);
        /** Telefonun saati biraz ileri olabilir. */
        private static final Duration CLOCK_SKEW = Duration.ofMinutes(5);
        private static final int MAX_EVENTS = 10_000;

        void check(Instant now) {
            require(source != null && source.kind() != null && List.of("pump", "loop").contains(source.kind()), tr("Kaynak türü pump veya loop olmalı"));
            require(isText(source.name(), 50), tr("Kaynak adı 1 ile 50 karakter arasında olmalı"));
            require(from != null && to != null && from.isBefore(to), tr("from ve to gerekli; from daha önce olmalı"));
            require(Duration.between(from, to).compareTo(MAX_LENGTH) <= 0, tr("Aralık en çok 8 gün olabilir"));
            require(!to.toInstant().isAfter(now.plus(CLOCK_SKEW)), tr("Aralık gelecekte bitemez"));
            require(events != null && events.size() <= MAX_EVENTS, tr("Kayıt listesi gerekli, en çok 10000 kayıt olabilir"));
            var ids = new HashSet<String>();
            for (var e : events) {
                require(e != null && isText(e.id, 200) && ids.add(e.id), tr("Her kaydın ayrı bir kimliği olmalı"));
                e.check(from, to);
            }
        }
    }

    /** Gönderilen kayıt. Bilinmeyen miktar gönderilmez; sıfır, "hiç verilmedi" demektir. */
    record Item(String id, String delivery, OffsetDateTime at, OffsetDateTime endsAt, Double requestedUnits, Double deliveredUnits, Double rateUnitsPerHour) {
        private void check(OffsetDateTime from, OffsetDateTime to) {
            require(at != null && !at.isBefore(from) && at.isBefore(to), tr("Kayıt zamanı from ile to arasında olmalı"));
            require(delivery != null && List.of("bolus", "microbolus", "basal").contains(delivery), tr("delivery bolus, microbolus veya basal olmalı"));
            require(inRange(requestedUnits) && inRange(deliveredUnits) && inRange(rateUnitsPerHour), tr("Miktar 0 ile 100 arasında olmalı"));
            var basal = "basal".equals(delivery);
            require(basal || endsAt == null && rateUnitsPerHour == null, tr("Bitiş ve hız yalnız bazalda olur"));
            require(endsAt == null || !endsAt.isBefore(at) && Duration.between(at, endsAt).compareTo(Duration.ofDays(1)) <= 0,
                    tr("Bazal başladıktan sonra, en çok 24 saat içinde bitmeli"));
        }

        private static boolean inRange(Double value) {
            return value == null || value >= 0 && value <= 100;
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Stored(String id, String delivery, String at, String readAt, String endsAt, Double requested, Double delivered, Double rate, String arrivedAt) {
        /** Miktarı kesinleştikten sonra okunan ve değişmeyen kayıt yeniden yazılmaz. */
        private boolean sameAs(Stored next) {
            return settled() && equals(new Stored(next.id, next.delivery, next.at, readAt, next.endsAt, next.requested, next.delivered, next.rate, arrivedAt));
        }

        /** İlk ulaştığı an yeniden okununca değişmez; önceden saklanmamışsa bilinmiyor kalır. */
        private Stored firstArrived(String first) {
            return new Stored(id, delivery, at, readAt, endsAt, requested, delivered, rate, first);
        }

        private boolean settled() {
            return !CareRules.instant(readAt).isBefore(CareRules.instant(at).plus(SETTLED_AFTER));
        }
    }

    /** until: kaynağın bu ana kadar okunduğu bilinir; eski kayıtlarda yoktur. */
    record Payload(Source source, String day, List<Stored> events, String until) {}

    private record Key(Source source, LocalDate day) {}

    private record Row(String id, List<Stored> events, String until) {}

    private final JdbcClient db;
    private final Seal seal;
    private final JsonMapper json;
    private final TransactionTemplate transaction;
    private final Map<Key, Row> days = new HashMap<>();

    PumpEvents(JdbcClient db, Seal seal, JsonMapper json, TransactionTemplate transaction) {
        this.db = db;
        this.seal = seal;
        this.json = json;
        this.transaction = transaction;
        reload();
    }

    /** Sunucunun başka bir kopyası yazdıysa bellekteki liste yenilenir. */
    void reload() {
        days.clear();
        db.sql("SELECT id, payload FROM sealed_insulin_day").query((row, n) -> {
            var id = row.getString("id");
            var payload = json.readValue(seal.open(id, row.getBytes("payload")), Payload.class);
            return days.put(new Key(payload.source, LocalDate.parse(payload.day)), new Row(id, payload.events, payload.until));
        }).list();
    }

    List<Event> all() {
        var result = new ArrayList<Event>();
        days.forEach((key, row) -> row.events.forEach(e -> result.add(event(key.source, e))));
        return result;
    }

    /**
     * Son günlerde kayıt gönderen, ama verisi geride kalan kaynaklar. O andan sonra verilen doz bilinmediği için doz hesabını durdurur.
     * Bırakılan pompa birkaç gün sonra kendiliğinden listeden düşer.
     */
    List<String> late(Instant now) {
        var until = new TreeMap<String, Instant>();
        days.forEach((key, row) -> {
            if (row.until != null) until.merge(key.source.name(), CareRules.instant(row.until), (a, b) -> a.isAfter(b) ? a : b);
        });
        return until.entrySet().stream().filter(e -> e.getValue().isBefore(now.minus(LATE)) && e.getValue().isAfter(now.minus(IN_USE)))
                .map(e -> tr("{0} kayıtları {1} zamanına kadar geldi. Sonrasında verilen insülin bilinmiyor; pompanın veya uygulamasının ekranına bakın.",
                        e.getKey(), DateTimeFormatter.ofPattern("dd.MM HH:mm").format(e.getValue().atOffset(CareRules.TURKEY)))).toList();
    }

    /** Kaynakta düzeltilen kayıt burada da düzelir, silinen silinir. Bir şey değişmediyse false döner. */
    boolean replace(Batch batch, Instant now) {
        var from = batch.from.toInstant();
        var to = batch.to.toInstant();
        var arrived = batch.events.stream().map(e -> stored(e, now)).collect(Collectors.groupingBy(e -> CareRules.day(e.at)));
        var changed = new HashMap<Key, Row>();
        var last = to.minusNanos(1).atOffset(CareRules.TURKEY).toLocalDate();
        for (var day = from.atOffset(CareRules.TURKEY).toLocalDate(); !day.isAfter(last); day = day.plusDays(1)) {
            var key = new Key(batch.source, day);
            var row = days.getOrDefault(key, new Row(UUID.randomUUID().toString(), List.of(), null));
            var old = row.events.stream().collect(Collectors.toMap(Stored::id, e -> e));
            var next = new ArrayList<Stored>();
            for (var e : row.events) {
                var at = CareRules.instant(e.at);
                if (at.isBefore(from) || !at.isBefore(to)) next.add(e);
            }
            for (var e : arrived.getOrDefault(day, List.of())) {
                next.removeIf(kept -> kept.id.equals(e.id));
                var before = old.get(e.id);
                next.add(before == null ? e : before.sameAs(e) ? before : e.firstArrived(before.arrivedAt));
            }
            // Kayıt gelmese de okunan an saklanır: "doz yok" ile "henüz bilinmiyor" ayrılsın.
            var until = day.equals(last) && (row.until == null || CareRules.instant(row.until).isBefore(to)) ? CareRules.iso(to) : row.until;
            if (!next.equals(row.events) || !Objects.equals(until, row.until)) changed.put(key, new Row(row.id, List.copyOf(next), until));
        }
        if (changed.isEmpty()) return false;
        // Ya bütün günler yazılır ya hiçbiri; bellekteki liste ancak yazma bitince değişir.
        transaction.executeWithoutResult(status -> changed.forEach(this::write));
        days.putAll(changed);
        return true;
    }

    private void write(Key key, Row row) {
        var payload = new Payload(key.source, key.day.toString(), row.events, row.until);
        db.sql("INSERT INTO sealed_insulin_day (id, payload) VALUES (:id, :payload) ON CONFLICT (id) DO UPDATE SET payload = excluded.payload")
                .param("id", row.id).param("payload", seal.close(row.id, json.writeValueAsBytes(payload))).update();
    }

    private static Stored stored(Item e, Instant now) {
        return new Stored(e.id, e.delivery, iso(e.at), CareRules.iso(now), iso(e.endsAt), e.requestedUnits, e.deliveredUnits, e.rateUnitsPerHour, CareRules.iso(now));
    }

    private static String iso(OffsetDateTime time) {
        return time == null ? null : CareRules.iso(time.toInstant());
    }

    private static Event event(Source source, Stored e) {
        // Kimlik adreste de kullanılır; kaynağın kimliğinde "/" gibi karakterler olabilir.
        var id = UUID.nameUUIDFromBytes((source.kind() + "\n" + source.name() + "\n" + e.id).getBytes(StandardCharsets.UTF_8)).toString();
        var bolus = !"basal".equals(e.delivery);
        var pending = bolus && !e.settled();
        var requested = e.requested == null && pending ? e.delivered : e.requested;
        var delivered = pending ? null : e.delivered;
        var status = pending ? "started" : bolus && delivered != null && requested != null && delivered < requested ? "partial" : "completed";
        return new Event("insulin", id, e.id, source, e.at, e.readAt, "verified", "U", null, null, null,
                e.delivery, status, requested, delivered, null, e.rate, e.endsAt,
                null, null, null, null, null, null, null, null, e.arrivedAt, null);
    }

    private static boolean isText(String value, int max) {
        return value != null && !value.isBlank() && value.length() <= max;
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
