package org.bakimgunlugu;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.bakimgunlugu.Model.Event;
import org.bakimgunlugu.Model.Source;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** Dosyadan alınan öğün, parmak ucu ve doz kayıtlarının şifreli deposu; her satır bir kaynağın bir günüdür. Sensör ölçümleri Glucose'dadır. */
@Repository
class ImportedRecords {
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Stored(String id, String type, String at, String receivedAt, Integer mgDl, BigDecimal carbsG, String delivery, BigDecimal requested, BigDecimal units, String kind) {}

    record Day(String source, String day, List<Stored> records) {}

    private final JdbcClient db;
    private final Seal seal;
    private final JsonMapper json;

    ImportedRecords(JdbcClient db, Seal seal, JsonMapper json) {
        this.db = db;
        this.seal = seal;
        this.json = json;
    }

    List<Day> days() {
        return db.sql("SELECT id, payload FROM sealed_import_day").query((row, n) -> open(row.getString("id"), row.getBytes("payload"))).list();
    }

    List<Event> all() {
        return days().stream().flatMap(d -> d.records().stream().map(r -> event(d.source(), r))).toList();
    }

    /** Aynı kimlikli kayıt yeniden eklenmez. */
    void add(String source, List<Stored> added) {
        added.stream().collect(Collectors.groupingBy(r -> CareRules.day(r.at()).toString(), TreeMap::new, Collectors.toList())).forEach((day, ofDay) -> {
            var id = id(source, day);
            var records = new ArrayList<>(db.sql("SELECT payload FROM sealed_import_day WHERE id = :id").param("id", id)
                    .query((row, n) -> open(id, row.getBytes("payload")).records()).optional().orElse(List.of()));
            for (var r : ofDay) if (records.stream().noneMatch(known -> known.id().equals(r.id()))) records.add(r);
            db.sql("INSERT INTO sealed_import_day (id, payload) VALUES (:id, :payload) ON CONFLICT (id) DO UPDATE SET payload = excluded.payload")
                    .param("id", id).param("payload", seal.close(id, json.writeValueAsBytes(new Day(source, day, records)))).update();
        });
    }

    void deleteSource(String source) {
        for (var d : days()) {
            if (d.source().equals(source)) db.sql("DELETE FROM sealed_import_day WHERE id = :id").param("id", id(source, d.day())).update();
        }
    }

    private Day open(String id, byte[] sealed) {
        return json.readValue(seal.open(id, sealed), Day.class);
    }

    private String id(String source, String day) {
        return seal.id("import/" + source + "/" + day);
    }

    private static Event event(String source, Stored r) {
        var insulin = "insulin".equals(r.type());
        var status = !insulin ? null : r.units() != null && r.requested() != null && r.units().compareTo(r.requested()) < 0 ? "partial" : "completed";
        // Dosyalarda öğünün adı yoktur; uydurulursa sık yenen öğünlere ve öğün karşılaştırmasına karışır.
        return new Event(r.type(), r.id(), r.id(), new Source(r.kind(), source), r.at(), r.receivedAt(), "verified",
                insulin ? "U" : "meal".equals(r.type()) ? "g" : "mg/dL", r.mgDl(), null, number(r.carbsG()), r.delivery(), status, number(r.requested()), number(r.units()),
                null, null, null, null, null, null, null, null, null, null, null);
    }

    private static Double number(BigDecimal value) {
        return value == null ? null : value.doubleValue();
    }
}
