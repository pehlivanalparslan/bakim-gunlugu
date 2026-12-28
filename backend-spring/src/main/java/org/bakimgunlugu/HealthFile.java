package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;
import static org.bakimgunlugu.Texts.trKey;
import static org.bakimgunlugu.Texts.trOf;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.bakimgunlugu.CareModel.CareRecord;
import org.bakimgunlugu.CareModel.Reminder;
import org.bakimgunlugu.CareModel.Todo;
import org.bakimgunlugu.HealthInput.DocumentInput;
import org.bakimgunlugu.HealthInput.Import;
import org.bakimgunlugu.HealthInput.MeasureInput;
import org.bakimgunlugu.HealthModel.Document;
import org.bakimgunlugu.HealthModel.DocumentType;
import org.bakimgunlugu.HealthModel.FileInfo;
import org.bakimgunlugu.HealthModel.HealthView;
import org.bakimgunlugu.HealthModel.Measure;
import org.bakimgunlugu.HealthModel.MeasureType;
import org.bakimgunlugu.HealthModel.Series;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Tıbbi belgeler (ÇÖZGER, ilaç raporu, tahlil çıktısı…) ve elle girilen ya da telefondan aktarılan sağlık verileri. */
@Component
class HealthFile {
    static final String PRESSURE = "bloodPressure";
    static final String OTHER_LAB = "otherLab";
    private static final String WEIGHT = "weight";
    private static final String HBA1C = "hba1c";
    private static final List<Integer> LATER_NOTICES = List.of(30, 7, 0);
    private static final int MAX_FILES = 10;
    private static final int MAX_VALUES = 100;
    private static final int AVERAGE_DAYS = 7;
    /** Karttaki kilo son ölçümden bu kadar ayrılırsa düşük şekerde verilecek miktar da belirgin değişir. */
    private static final BigDecimal WEIGHT_DRIFT = new BigDecimal("0.10");

    /**
     * ÇÖZGER metni: Çocuklar İçin Özel Gereksinim Değerlendirmesi Hakkında Yönetmelik, madde 11. Uyarı günleri uygulamanın seçimidir;
     * ilaç ve malzeme raporlarının süresi rapordan okunur, uygulama süre varsaymaz.
     */
    static final Map<String, DocumentType> DOCUMENTS = index(List.of(
            new DocumentType("cozger", trKey("ÇÖZGER raporu"), 90,
                    trKey("Süreli raporun bitmesine 6 aydan az kalınca yenisi istenebilir. Süreli ve sürekli rapor 18 yaş dolunca geçersiz olur.")),
            new DocumentType("medicationReport", trKey("İlaç kullanım raporu"), 30, trKey("Bitiş tarihini raporun üstünden yazın; bitmeden önce burada uyarı çıkar.")),
            new DocumentType("deviceReport", trKey("Sensör, pompa veya malzeme raporu"), 30, trKey("Sensör ve pompanın ayrı raporu varsa ayrı adla ekleyin.")),
            new DocumentType("disabilityReport", trKey("Engelli sağlık kurulu raporu"), 90, null),
            new DocumentType("labResult", trKey("Tahlil sonucu"), null, trKey("İzlemek istediğiniz değerleri Sağlık verileri bölümüne ayrıca yazın; belge okunmaz.")),
            new DocumentType("epicrisis", trKey("Epikriz veya muayene notu"), null, null),
            new DocumentType("prescription", trKey("Reçete"), 7, null),
            new DocumentType("treatmentPlan", trKey("Okul veya tedavi planı"), 30, null),
            new DocumentType("vaccination", trKey("Aşı kaydı"), null, null),
            new DocumentType("other", trKey("Diğer belge"), 30, null)), DocumentType::code);

    static final Map<String, MeasureType> MEASURES = index(List.of(
            type(WEIGHT, trKey("Kilo"), "kg", "growth", 1, "1", "300"),
            type("height", trKey("Boy"), "cm", "growth", 1, "30", "250"),
            type(PRESSURE, trKey("Tansiyon"), "mmHg", "vital", 0, "40", "300"),
            type("restingHeartRate", trKey("Dinlenme nabzı"), trKey("atım/dk"), "vital", 0, "20", "250"),
            type("tsh", "TSH", "mIU/L", "lab", 3, "0", "1000"),
            type("freeT4", trKey("Serbest T4"), "ng/dL", "lab", 2, "0", "50"),
            type("ttgIga", trKey("Doku transglutaminaz IgA (çölyak)"), "U/mL", "lab", 2, "0", "100000"),
            type("urineAcr", trKey("İdrar albümin/kreatinin"), "mg/g", "lab", 2, "0", "100000"),
            type("creatinine", trKey("Kreatinin"), "mg/dL", "lab", 2, "0", "50"),
            type("ldl", trKey("LDL kolesterol"), "mg/dL", "lab", 1, "0", "2000"),
            type("hdl", trKey("HDL kolesterol"), "mg/dL", "lab", 1, "0", "500"),
            type("triglycerides", trKey("Trigliserit"), "mg/dL", "lab", 1, "0", "20000"),
            type("vitaminD", trKey("D vitamini"), "ng/mL", "lab", 1, "0", "1000"),
            type("cPeptide", trKey("C-peptit"), "ng/mL", "lab", 3, "0", "100"),
            type(OTHER_LAB, trKey("Diğer tahlil"), "", "lab", 3, "0", "1000000"),
            type("steps", trKey("Adım"), trKey("adım"), "daily", 0, "0", "200000"),
            type("activeMinutes", trKey("Hareketli süre"), trKey("dakika"), "daily", 0, "0", "1440"),
            type("sleepHours", trKey("Uyku"), trKey("saat"), "daily", 1, "0", "24")), MeasureType::code);

    /** Silinen belgeye başka kopyadan dosya eklenmesin, dosya sınırı aşılmasın diye değişiklikler sırayla yapılır. */
    private static final String SHARED = "health";

    private record Sample(List<Document> documents, List<Measure> measures) {}

    record Content(String type, byte[] bytes) {}

    /** Belgelerden ve sağlık verilerinden gelen işler. */
    record Notices(List<Todo> todos, List<Reminder> reminders) {
        static final Notices NONE = new Notices(List.of(), List.of());
    }

    /** Belgeye dosya eklenememesinin nedeni kullanıcıya gösterilir. */
    enum Added { DONE, NO_DOCUMENT, TOO_MANY, FULL }

    private final JdbcClient db;
    private final Seal seal;
    private final JsonMapper json;
    private final DocumentStore store;
    private final SharedState shared;
    private final Sample sample;

    HealthFile(JdbcClient db, Seal seal, JsonMapper json, DocumentStore store, SharedState shared, Mode mode) throws IOException {
        this.db = db;
        this.seal = seal;
        this.json = json;
        this.store = store;
        this.shared = shared;
        if (mode.personal()) {
            sample = new Sample(List.of(), List.of());
        } else {
            try (var in = new ClassPathResource("sample-health.json").getInputStream()) {
                sample = json.readValue(in, Sample.class);
            }
        }
    }

    // Belgeler

    void saveDocument(UUID id, DocumentInput d) {
        save("document/" + id, new Document(id.toString(), d.type(), text(d.title()), d.issued(), d.validUntil(), text(d.institution()), text(d.notes()),
                d.noticeDays(), null, null, null, null));
    }

    void deleteDocument(UUID id) {
        var files = shared.change(SHARED, previous -> {
            var list = db.sql("SELECT id FROM sealed_health_file WHERE document = :document").param("document", id.toString()).query(String.class).list();
            db.sql("DELETE FROM sealed_health_file WHERE document = :document").param("document", id.toString()).update();
            db.sql("DELETE FROM sealed_health WHERE id = :id").param("id", "document/" + id).update();
            return list;
        });
        files.forEach(file -> store.delete(fileName(id, file)));
    }

    /** Aynı kimlikle yinelenen gönderim ikinci dosya oluşturmaz. Depo veritabanı dışında olabilir: içerik satırdan önce yazılır, sonra silinir. */
    /** limit: günlükteki bütün dosyaların toplam baytı; null ise sınır yoktur. */
    Added addFile(UUID document, UUID file, Content content, Long limit) {
        return shared.change(SHARED, previous -> addAlone(document, file, content, limit));
    }

    private Added addAlone(UUID document, UUID file, Content content, Long limit) {
        if (db.sql("SELECT COUNT(*) FROM sealed_health WHERE id = :id").param("id", "document/" + document).query(Integer.class).single() == 0) return Added.NO_DOCUMENT;
        var others = db.sql("SELECT COUNT(*) FROM sealed_health_file WHERE document = :document AND id <> :id")
                .param("document", document.toString()).param("id", file.toString()).query(Integer.class).single();
        if (others >= MAX_FILES) return Added.TOO_MANY;
        var name = fileName(document, file);
        if (limit != null && storedExcept(name) + content.bytes().length > limit) return Added.FULL;
        store.put(name, seal.close(name, content.bytes()));
        var info = new FileInfo(file.toString(), content.type(), content.bytes().length, Instant.now().toString());
        db.sql("INSERT INTO sealed_health_file (document, id, info) VALUES (:document, :id, :info) ON CONFLICT (document, id) DO UPDATE SET info = excluded.info")
                .param("document", document.toString()).param("id", file.toString()).param("info", seal.close(name + "/info", json.writeValueAsBytes(info))).update();
        return Added.DONE;
    }

    private long storedExcept(String name) {
        return db.sql("SELECT document, id, info FROM sealed_health_file").query((row, n) -> {
            var other = fileName(row.getString("document"), row.getString("id"));
            return other.equals(name) ? 0L : json.readValue(seal.open(other + "/info", row.getBytes("info")), FileInfo.class).bytes();
        }).list().stream().mapToLong(Number::longValue).sum();
    }

    Optional<Content> file(UUID document, UUID file) {
        var name = fileName(document, file);
        return db.sql("SELECT info FROM sealed_health_file WHERE document = :document AND id = :id")
                .param("document", document.toString()).param("id", file.toString())
                .query((row, n) -> json.readValue(seal.open(name + "/info", row.getBytes("info")), FileInfo.class)).optional()
                .flatMap(info -> store.get(name).map(sealed -> new Content(info.type(), seal.open(name, sealed))));
    }

    void deleteFile(UUID document, UUID file) {
        db.sql("DELETE FROM sealed_health_file WHERE document = :document AND id = :id").param("document", document.toString()).param("id", file.toString()).update();
        store.delete(fileName(document, file));
    }

    private static String fileName(Object document, Object file) {
        return "health-file/" + document + "/" + file;
    }

    // Ölçüler

    void saveMeasure(UUID id, MeasureInput m) {
        save("measure/" + id, m.measure(id.toString()));
    }

    void deleteMeasure(UUID id) {
        db.sql("DELETE FROM sealed_health WHERE id = :id").param("id", "measure/" + id).update();
    }

    /** Aynı kaynağın aynı günü yeniden gelirse eskisinin yerine geçer: bugünün adımı akşam artmış olabilir. */
    void saveImport(Import data) {
        var source = data.source().strip();
        shared.change(SHARED, previous -> {
            for (var m : data.measures()) {
                var name = seal.id("health-import/" + source + "/" + m.type() + "/" + m.day());
                var id = UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.US_ASCII)).toString();
                save("measure/" + id, new Measure(id, m.type(), m.day(), m.value(), m.value2(), null, null, null, null, source, null));
            }
            return null;
        });
    }

    void deleteImport(String source) {
        shared.change(SHARED, previous -> {
            read("measure/", Measure.class).stream().filter(m -> source.equals(m.source())).forEach(m -> deleteMeasure(UUID.fromString(m.id())));
            return null;
        });
    }

    // Satır adı da doğrulanır; içerik başka tablodaki veya kimlikteki kayda taşınamaz.
    private void save(String id, Object value) {
        db.sql("INSERT INTO sealed_health (id, payload) VALUES (:id, :payload) ON CONFLICT (id) DO UPDATE SET payload = excluded.payload")
                .param("id", id).param("payload", seal.close("health/" + id, json.writeValueAsBytes(value))).update();
    }

    private <T> List<T> read(String prefix, Class<T> type) {
        return db.sql("SELECT id, payload FROM sealed_health WHERE id LIKE :prefix").param("prefix", prefix + "%")
                .query((row, n) -> json.readValue(seal.open("health/" + row.getString("id"), row.getBytes("payload")), type)).list();
    }

    // Görünüm

    private List<Document> documents() {
        var files = new LinkedHashMap<String, List<FileInfo>>();
        db.sql("SELECT document, id, info FROM sealed_health_file").query(row -> {
            var document = row.getString("document");
            files.computeIfAbsent(document, d -> new ArrayList<>())
                    .add(json.readValue(seal.open(fileName(document, row.getString("id")) + "/info", row.getBytes("info")), FileInfo.class));
        });
        files.values().forEach(list -> list.sort(Comparator.comparing(f -> Instant.parse(f.addedAt()))));
        return Stream.concat(sample.documents().stream(), read("document/", Document.class).stream().map(d -> new Document(d.id(), d.type(), d.title(), d.issued(),
                d.validUntil(), d.institution(), d.notes(), d.noticeDays(), files.getOrDefault(d.id(), List.of()), null, null, true))).toList();
    }

    private List<Measure> measures() {
        return Stream.concat(sample.measures().stream(), read("measure/", Measure.class).stream().map(m -> new Measure(m.id(), m.type(), m.day(), m.value(),
                m.value2(), m.name(), m.unit(), m.low(), m.high(), m.source(), m.source() == null ? true : null))).toList();
    }

    /** HbA1c iki yerde sorulmasın diye Bakım'daki düzenli kontrollerden alınır. */
    HealthView view(LocalDate today, List<CareRecord> care) {
        var hba1c = care.stream().filter(r -> r.valuePercent() != null).map(r -> new Measure(r.id(), HBA1C, CareRules.day(r.at()), r.valuePercent(), null, null, null,
                null, null, tr("Düzenli kontroller"), null));
        return view(today, documents(), Stream.concat(hba1c, measures().stream()).toList());
    }

    static HealthView view(LocalDate today, List<Document> documents, List<Measure> measures) {
        var sources = measures.stream().filter(m -> !m.type().equals(HBA1C)).map(Measure::source).filter(Objects::nonNull).distinct().sorted().toList();
        return new HealthView(today, DOCUMENTS.values().stream().map(DocumentType::translated).toList(), MEASURES.values().stream().map(MeasureType::translated).toList(), dated(documents, today), series(measures, today), sources);
    }

    /** Yakında dolanlar önce, sonra yeniden eskiye. */
    private static List<Document> dated(List<Document> all, LocalDate today) {
        var order = List.of("expired", "soon");
        return all.stream().map(d -> {
            var notice = noticeDays(d);
            var left = d.validUntil() == null ? null : (int) ChronoUnit.DAYS.between(today, d.validUntil());
            var status = left == null ? "undated" : all.stream().anyMatch(other -> replaces(other, d)) ? "replaced"
                    : left < 0 ? "expired" : notice != null && left <= notice ? "soon" : "ok";
            return new Document(d.id(), d.type(), title(d), d.issued(), d.validUntil(), d.institution(), d.notes(), d.noticeDays(), d.files() == null ? List.of() : d.files(),
                    status, left, d.editable());
        }).sorted(Comparator.comparing((Document d) -> order.contains(d.status()) ? order.indexOf(d.status()) : order.size())
                .thenComparing(d -> Objects.requireNonNullElse(d.issued(), LocalDate.MIN), Comparator.reverseOrder()).thenComparing(Document::id)).toList();
    }

    private static Integer noticeDays(Document d) {
        return d.noticeDays() == null ? DOCUMENTS.get(d.type()).noticeDays() : d.noticeDays();
    }

    /** Aynı ad ve türde, daha sonra biten veya daha yeni tarihli süresiz belge eskisinin yerine geçer. */
    private static boolean replaces(Document newer, Document older) {
        if (newer == older || !newer.type().equals(older.type()) || !fold(titleKey(newer)).equals(fold(titleKey(older)))) return false;
        if (newer.validUntil() != null) return newer.validUntil().isAfter(older.validUntil());
        return newer.issued() != null && older.issued() != null && newer.issued().isAfter(older.issued());
    }

    private static String title(Document d) {
        return d.title() == null ? trOf(titleKey(d)) : d.title();
    }

    private static String titleKey(Document d) {
        return d.title() == null ? DOCUMENTS.get(d.type()).name() : d.title();
    }

    private static List<Series> series(List<Measure> all, LocalDate today) {
        var groups = new LinkedHashMap<String, List<Measure>>();
        var types = Stream.concat(Stream.of(HBA1C), MEASURES.keySet().stream()).toList();
        all.stream().sorted(Comparator.comparing((Measure m) -> types.indexOf(m.type())).thenComparing(m -> fold(Objects.requireNonNullElse(m.name(), "")))
                .thenComparing(Measure::day, Comparator.reverseOrder()).thenComparing(Measure::id))
                // Aynı adlı tahlil başka birimle yazıldıysa değerler karşılaştırılamaz.
                .forEach(m -> groups.computeIfAbsent(m.type() + "|" + fold(Objects.requireNonNullElse(m.name(), "")) + "|" + m.unit(), k -> new ArrayList<>()).add(m));
        return groups.values().stream().map(values -> {
            var last = values.getFirst();
            var type = MEASURES.get(last.type());
            return new Series(last.type(), type == null ? "HbA1c" : last.name() == null ? trOf(type.name()) : last.name(),
                    type == null ? "%" : last.unit() == null ? trOf(type.unit()) : last.unit(), type == null ? "lab" : type.group(),
                    type != null && type.group().equals("daily") ? average(values, today, type.decimals()) : null, range(last),
                    values.stream().limit(MAX_VALUES).toList());
        }).toList();
    }

    /** Bugün henüz bitmediği için ortalamaya girmez. Ölçülmeyen gün sıfır sayılmaz. */
    private static BigDecimal average(List<Measure> values, LocalDate today, int decimals) {
        var days = new LinkedHashMap<LocalDate, BigDecimal>();
        for (var m : values) {
            // İki kaynak aynı günü sayıyorsa toplanmaz.
            if (m.day().isBefore(today) && !m.day().isBefore(today.minusDays(AVERAGE_DAYS))) days.merge(m.day(), m.value(), BigDecimal::max);
        }
        if (days.isEmpty()) return null;
        return days.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add).divide(BigDecimal.valueOf(days.size()), decimals, RoundingMode.HALF_UP);
    }

    private static String range(Measure m) {
        if (m.low() == null && m.high() == null) return null;
        if (m.low() != null && m.value().compareTo(m.low()) < 0) return "below";
        return m.high() != null && m.value().compareTo(m.high()) > 0 ? "above" : "inside";
    }

    /** Bakım'daki "Yapılacaklar" ve telefon hatırlatmaları için. */
    Notices notices(Instant now, BigDecimal cardWeight) {
        var view = view(now.atOffset(CareRules.TURKEY).toLocalDate(), documents(), measures());
        return new Notices(todos(view, cardWeight), reminders(view, now));
    }

    /**
     * Belgenin bitişinden önce seçilen günde, sonra 30 ve 7 gün kala ve son gün. Uygulama aylarca açılmayabilir; bu yüzden yalnız sıradaki
     * değil hepsi telefona gider. Kimlik sıraya göredir: uygulama açılınca eski bildirimin yerini sıradaki alır.
     */
    static List<Reminder> reminders(HealthView view, Instant now) {
        var result = new ArrayList<Reminder>();
        for (var d : view.documents()) {
            var notice = noticeDays(d);
            if (d.validUntil() == null || notice == null || d.status().equals("replaced")) continue;
            var next = Stream.concat(Stream.of(notice), LATER_NOTICES.stream().filter(days -> days < notice))
                    .filter(days -> CareRules.instant(Care.morning(d.validUntil().minusDays(days))).isAfter(now)).toList();
            for (var i = 0; i < next.size(); i++) {
                var days = next.get(i);
                result.add(new Reminder("document-" + d.id() + (i == 0 ? "" : "-" + (i + 1)), Care.morning(d.validUntil().minusDays(days)),
                        days == 0 ? tr("{0}: bugün son gün", d.title()) : tr("{0}: {1} gün kaldı", d.title(), days),
                        days == 0 ? tr("Yenilediyseniz yeni belgeyi Bakım bölümüne ekleyin.") : tr("Süresi dolmadan yenilemek için randevu alın.")));
            }
        }
        return result;
    }

    static List<Todo> todos(HealthView view, BigDecimal cardWeight) {
        var todos = new ArrayList<Todo>();
        for (var d : view.documents()) {
            if (d.status().equals("expired")) todos.add(new Todo("stop", tr("{0}: süresi doldu", d.title())));
            if (d.status().equals("soon")) todos.add(new Todo("caution", d.title() + (d.daysLeft() == 0 ? tr(": süresi bugün doluyor") : tr(": süresinin dolmasına {0} gün kaldı", d.daysLeft()))));
        }
        view.series().stream().filter(s -> s.type().equals(WEIGHT)).map(s -> s.values().getFirst().value()).findFirst()
                .filter(weight -> cardWeight != null && weight.subtract(cardWeight).abs().compareTo(cardWeight.multiply(WEIGHT_DRIFT)) >= 0)
                .ifPresent(weight -> todos.add(new Todo("caution", tr("Acil durum kartında kilo {0} kg, son ölçüm {1} kg; kartı güncelleyin", number(cardWeight), number(weight)))));
        return todos;
    }

    static String number(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString().replace(".", Texts.decimal());
    }

    private static String text(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static String fold(String text) {
        return text.strip().toLowerCase(Locale.forLanguageTag("tr"));
    }

    private static MeasureType type(String code, String name, String unit, String group, int decimals, String min, String max) {
        return new MeasureType(code, name, unit, group, decimals, new BigDecimal(min), new BigDecimal(max));
    }

    private static <T> Map<String, T> index(List<T> values, java.util.function.Function<T, String> key) {
        var map = new LinkedHashMap<String, T>();
        values.forEach(v -> map.put(key.apply(v), v));
        return Collections.unmodifiableMap(map);
    }
}
