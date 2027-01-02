package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;
import static org.bakimgunlugu.Texts.trKey;
import static org.bakimgunlugu.Texts.trOf;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.bakimgunlugu.CareModel.Card;
import org.bakimgunlugu.CareModel.CardView;
import org.bakimgunlugu.CareModel.CareRecord;
import org.bakimgunlugu.CareModel.CareView;
import org.bakimgunlugu.CareModel.Checkup;
import org.bakimgunlugu.CareModel.Device;
import org.bakimgunlugu.CareModel.Ketone;
import org.bakimgunlugu.CareModel.Reminder;
import org.bakimgunlugu.CareModel.Site;
import org.bakimgunlugu.CareModel.Supply;
import org.bakimgunlugu.CareModel.Todo;
import org.bakimgunlugu.CareModel.Trip;
import org.bakimgunlugu.CareSupplies.Move;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/** Bakım bölümü: cihaz değişimleri, malzeme, keton, egzersiz, kontroller ve acil durum kartı. */
@Component
class Care {
    /** Değişimi izlenen parçalar ve uyarı metnindeki adları. */
    static final Map<String, String> ITEMS = ordered("sensor", trKey("Sensör"), "set", trKey("İnfüzyon seti"), "reservoir", trKey("Rezervuar"), "battery", trKey("Pompa pili"));
    static final Set<String> ON_BODY = Set.of("sensor", "set");
    static final List<String> SITES = List.of("abdomenLeft", "abdomenRight", "thighLeft", "thighRight", "armLeft", "armRight", "buttockLeft", "buttockRight");
    static final Map<String, String> TESTS = ordered("hba1c", "HbA1c", "kidney", trKey("İdrarda albümin (böbrek)"), "nerve", trKey("Ayak ve sinir muayenesi"),
            "thyroid", trKey("Tiroit"), "celiac", trKey("Çölyak"), "eye", trKey("Göz dibi"), "lipid", trKey("Kan yağları"));
    /** Yaygın aralıklar (ay). Kullanıcı kayıtta değiştirebilir; ilk kontrolün zamanı yaşa ve tanı süresine bağlıdır. */
    private static final Map<String, Integer> DEFAULT_MONTHS =
            Map.of("hba1c", 3, "kidney", 12, "nerve", 12, "thyroid", 24, "celiac", 24, "eye", 24, "lipid", 36);

    private static final List<String> LEVELS = List.of("emergency", "stop", "caution");
    private static final String CARD_ID = "card";
    private static final Duration SOON = Duration.ofHours(24);
    private static final Duration WATCH = Duration.ofHours(24);
    /** Telefondaki kart kopyasının süresi. Uzaktan silinemeyen kopya sonsuza kadar açılmasın; iki haftalık geziye yetsin. */
    private static final Duration OFFLINE = Duration.ofDays(14);
    private static final Duration KETONE_REPEAT = Duration.ofHours(2);
    private static final int LOW_STOCK_DAYS = CareSupplies.LOW_STOCK_DAYS;
    private static final int NOTICE_DAYS = CareSupplies.NOTICE_DAYS;
    private static final int LAST_NOTICE_DAYS = 7;

    private static final Set<String> OWNER_KINDS = Set.of("note", "question", "sleep", "trip");

    private record Sample(Card card, List<CareRecord> records) {}

    private final JdbcClient db;
    private final Seal seal;
    private final JsonMapper json;
    private final HealthFile health;
    private final Sample sample;
    private final TransactionTemplate transaction;

    Care(JdbcClient db, Seal seal, JsonMapper json, HealthFile health, TransactionTemplate transaction, Mode mode) throws IOException {
        this.db = db;
        this.seal = seal;
        this.json = json;
        this.transaction = transaction;
        this.health = health;
        sample = mode.personal() ? new Sample(null, List.of()) : readSample();
    }

    private Sample readSample() throws IOException {
        try (var in = new ClassPathResource("sample-care.json").getInputStream()) {
            return json.readValue(in, Sample.class);
        }
    }

    void save(UUID id, CareInput input, Instant now) {
        var record = input.record(id.toString(), now);
        if (record.kind().equals("question") && Boolean.TRUE.equals(record.share())) {
            var selected = records().stream().filter(VisitSummary::isSelectedQuestion).filter(r -> !r.id().equals(record.id())).count();
            CareInput.require(selected < VisitSummary.QUESTIONS, tr("Randevu özetine en çok 3 soru seçilebilir; önce birinin seçimini kaldırın"));
        }
        // Ülkeyi henüz bilmeyen eski uygulama listeyi işaretleyince ülke ve uçuş silinmesin.
        if (record.kind().equals("trip") && record.plan() == null) {
            var known = records().stream().filter(r -> r.id().equals(record.id())).findFirst();
            store(id.toString(), known.map(r -> record.with(r.plan())).orElse(record));
            return;
        }
        store(id.toString(), record);
    }

    void delete(UUID id) {
        db.sql("DELETE FROM sealed_care WHERE id = :id").param("id", id.toString()).update();
    }

    void saveCard(Card card, Instant now) {
        store(CARD_ID, card.savedAt(CareRules.iso(now)));
    }

    void move(UUID id, Move move, Instant now) {
        move.check();
        transaction.executeWithoutResult(status -> {
            // Yanıtı kaybolan istek yinelendi: taşıma zaten yapılmıştır.
            if (payload(move.newId().toString()).isPresent()) return;
            var stored = payload(id.toString()).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, tr("Malzeme kaydı yok")));
            var record = open(id.toString(), stored, CareRecord.class);
            CareInput.require(record.kind().equals("supply"), tr("Yalnız malzeme taşınabilir"));
            var remaining = CareSupplies.remaining(records()).get(record.id());
            if (move.count() > remaining) throw new ResponseStatusException(HttpStatus.CONFLICT, tr("Bu yerde {0} adet kaldı", remaining));
            var next = seal.close("care/" + id, json.writeValueAsBytes(CareSupplies.counted(record, record.count() - move.count())));
            // İki kişi aynı kutuyu aynı anda taşırsa ikincisi eski sayıya göre yazamaz.
            var changed = db.sql("UPDATE sealed_care SET payload = :next WHERE id = :id AND payload = :stored")
                    .param("next", next).param("id", id.toString()).param("stored", stored).update();
            if (changed != 1) throw new ResponseStatusException(HttpStatus.CONFLICT, tr("Stok bu sırada değişti"));
            var moved = move.newId().toString();
            store(moved, CareSupplies.moved(record, moved, move, now));
        });
    }

    private Optional<byte[]> payload(String id) {
        return db.sql("SELECT payload FROM sealed_care WHERE id = :id").param("id", id).query((row, n) -> row.getBytes("payload")).optional();
    }

    private <T> T open(String id, byte[] payload, Class<T> type) {
        return json.readValue(seal.open("care/" + id, payload), type);
    }

    List<CareRecord> records() {
        var records = new ArrayList<>(sample.records());
        records.addAll(read("id <> :card", CareRecord.class));
        return records;
    }

    // Ek veri "care/" ile başlar: içerik günlük kayıtlarının tablosuna taşınamaz.
    private void store(String id, Object value) {
        db.sql("INSERT INTO sealed_care (id, payload) VALUES (:id, :payload) ON CONFLICT (id) DO UPDATE SET payload = excluded.payload")
                .param("id", id).param("payload", seal.close("care/" + id, json.writeValueAsBytes(value))).update();
    }

    private <T> List<T> read(String where, Class<T> type) {
        return db.sql("SELECT id, payload FROM sealed_care WHERE " + where).param("card", CARD_ID)
                .query((row, n) -> open(row.getString("id"), row.getBytes("payload"), type)).list();
    }

    CareView view(Instant now) {
        return view(records(), card(), health.todos(day(now), weight(card())), now);
    }

    /** Yapılacaklar ve hatırlatmalar da yalnız kişinin görebildiği kayıtlardan çıkar. */
    CareView view(Instant now, Person person) {
        if (person.isOwner()) return view(now);
        var card = card();
        var records = records().stream().filter(r -> !OWNER_KINDS.contains(r.kind())).toList();
        return view(records, person.may(Permission.CARD) ? card : null,
                person.may(Permission.HEALTH) ? health.todos(day(now), weight(card)) : List.of(), now).forPerson(person);
    }

    /** Not, soru, uyku ve seyahat kişiseldir; bakım izni olan kişi de göremez ve değiştiremez. */
    void requireAccess(Person person, UUID id, String kind) {
        if (person.isOwner()) return;
        var stored = payload(id.toString()).map(p -> open(id.toString(), p, CareRecord.class).kind()).orElse(kind);
        if (OWNER_KINDS.contains(kind) || OWNER_KINDS.contains(stored)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, tr("Bu kaydı yalnız günlüğün sahibi değiştirebilir"));
    }

    private Card card() {
        return read("id = :card", Card.class).stream().findFirst().orElse(sample.card());
    }

    private static LocalDate day(Instant now) {
        return now.atOffset(CareRules.TURKEY).toLocalDate();
    }

    private static BigDecimal weight(Card card) {
        return card == null ? null : card.weightKg();
    }

    /** healthTodos: belgelerden ve sağlık verilerinden gelen işler. */
    static CareView view(List<CareRecord> all, Card card, List<Todo> healthTodos, Instant now) {
        var records = all.stream().sorted(Comparator.comparing((CareRecord r) -> instant(r)).reversed().thenComparing(CareRecord::id)).toList();
        var today = now.atOffset(CareRules.TURKEY).toLocalDate();
        var devices = ITEMS.keySet().stream().map(item -> device(records, item, now)).toList();
        var supplies = CareSupplies.supplies(records, today);
        var stocks = CareSupplies.stocks(records, supplies);
        var checkups = TESTS.keySet().stream().map(test -> checkup(records, test, today)).toList();
        var sites = SITES.stream().map(site -> new Site(site, records.stream().filter(r -> site.equals(r.site()))
                .findFirst().map(CareRecord::at).orElse(null))).toList();
        var ketone = records.stream().filter(r -> r.kind().equals("ketone")).findFirst()
                .filter(r -> instant(r).isAfter(now.minus(WATCH))).map(r -> ketone(r, now)).orElse(null);
        var watch = records.stream().filter(r -> r.kind().equals("exercise"))
                .map(r -> instant(r).plus(Duration.ofMinutes(r.minutes())).plus(WATCH)).max(Comparator.naturalOrder())
                .filter(until -> until.isAfter(now)).map(CareRules::iso).orElse(null);
        var severeLow = records.stream().anyMatch(r -> r.kind().equals("hypo") && Boolean.TRUE.equals(r.severe()) && instant(r).isAfter(now.minus(WATCH)));
        var status = cardStatus(card, today);
        var trips = Trips.view(records, supplies, today);
        var others = Stream.concat(Trips.todos(trips, today).stream(), healthTodos.stream()).toList();
        return new CareView(CareRules.iso(now), todos(devices, supplies, checkups, ketone, severeLow, watch, status, others), devices, sites, nextSite(sites, devices), supplies,
                checkups, ketone, watch, new CardView(card, CareAdvice.card(card == null ? null : card.weightKg()), status, CareRules.iso(now.plus(OFFLINE))), records,
                reminders(records, devices, supplies, checkups, ketone, card, trips, now), stocks, trips, null);
    }

    private static String cardStatus(Card card, LocalDate today) {
        if (card == null || card.validUntil() == null) return "undated";
        return card.validUntil().isBefore(today) ? "expired" : !card.validUntil().isAfter(today.plusDays(NOTICE_DAYS)) ? "soon" : "ok";
    }

    private static Device device(List<CareRecord> records, String item, Instant now) {
        return lastChange(records, item).map(r -> {
            var due = instant(r).plus(Duration.ofDays(r.lastsDays()));
            var status = !due.isAfter(now) ? "due" : !due.isAfter(now.plus(SOON)) ? "soon" : "ok";
            return new Device(item, r.id(), r.at(), CareRules.iso(due), r.site(), status);
        }).orElse(new Device(item, null, null, null, null, "unrecorded"));
    }

    static Optional<CareRecord> lastChange(List<CareRecord> records, String item) {
        return records.stream().filter(r -> r.kind().equals("change") && item.equals(r.item())).findFirst();
    }

    /** Daha önce kullanılan bölgelerden en uzun süredir dinleneni; şu an takılı olan bölge önerilmez. */
    private static String nextSite(List<Site> sites, List<Device> devices) {
        var inUse = devices.stream().map(Device::site).filter(Objects::nonNull).toList();
        return sites.stream().filter(s -> s.lastUsedAt() != null && !inUse.contains(s.site()))
                .min(Comparator.comparing(s -> CareRules.instant(s.lastUsedAt()))).map(Site::site).orElse(null);
    }

    private static Checkup checkup(List<CareRecord> records, String test, LocalDate today) {
        return records.stream().filter(r -> r.kind().equals("checkup") && test.equals(r.test())).findFirst().map(r -> {
            var last = instant(r).atOffset(CareRules.TURKEY).toLocalDate();
            var next = last.plusMonths(r.everyMonths());
            var status = !next.isAfter(today) ? "due" : !next.isAfter(today.plusDays(NOTICE_DAYS)) ? "soon" : "ok";
            return new Checkup(test, r.everyMonths(), r.id(), last, next, r.valuePercent(), status);
        }).orElse(new Checkup(test, DEFAULT_MONTHS.get(test), null, null, null, null, "unrecorded"));
    }

    private static Ketone ketone(CareRecord r, Instant now) {
        var advice = CareAdvice.ketone(r.ketoneMmolL(), Boolean.TRUE.equals(r.vomiting()));
        var due = !advice.level().equals("ok") && !instant(r).plus(KETONE_REPEAT).isAfter(now);
        return new Ketone(r.id(), r.at(), r.ketoneMmolL(), due, advice);
    }

    /** Önemliden önemsize, kısa ve kendi başına anlaşılır satırlar. */
    private static List<Todo> todos(List<Device> devices, List<Supply> supplies, List<Checkup> checkups, Ketone ketone, boolean severeLow, String watch, String card,
            List<Todo> others) {
        var todos = new ArrayList<Todo>();
        if (ketone != null && !ketone.advice().level().equals("ok")) {
            todos.add(new Todo(ketone.advice().level(), tr("Keton {0} mmol/L: {1}{2}", number(ketone.ketoneMmolL()), ketone.advice().title(), (ketone.remeasureDue() ? tr(". Ölçümün üzerinden 2 saat geçti, yeniden ölçün") : ""))));
        }
        for (var d : devices) {
            if (d.status().equals("due")) todos.add(new Todo("stop", tr("{0} değişim zamanı geçti", trOf(ITEMS.get(d.item())))));
            if (d.status().equals("soon")) todos.add(new Todo("caution", tr("{0} 24 saat içinde değişmeli", trOf(ITEMS.get(d.item())))));
        }
        if (severeLow) todos.add(new Todo("stop", tr("Son 24 saatte ağır düşük şeker kaydı var; bugün egzersiz yapılmaz")));
        if (watch != null) todos.add(new Todo("caution", tr("Egzersiz sonrası şeker geç düşebilir; gece de kontrol edin")));
        for (var s : supplies) {
            switch (s.status()) {
                case "expired" -> todos.add(new Todo("stop", tr("{0}: son kullanma tarihi geçti", s.name())));
                case "out" -> {
                    var elsewhere = supplies.stream().filter(o -> s.item() != null && s.item().equals(o.item()) && o.remaining() > 0).toList();
                    if (elsewhere.isEmpty()) todos.add(new Todo("stop", tr("{0}: bitti", s.name())));
                    else if (s.place() != null && elsewhere.stream().noneMatch(o -> s.place().equals(o.place()))) {
                        todos.add(new Todo("caution", tr("{0}: {1} stoğu bitti", s.name(), trOf(CareSupplies.PLACES.get(s.place())).toLowerCase(Texts.locale()))));
                    }
                }
                case "low" -> todos.add(new Todo("caution", tr("{0}: {1} adet kaldı", s.name(), CareSupplies.total(supplies, s))));
                case "expiring" -> todos.add(new Todo("caution", tr("{0}: son kullanma tarihi yaklaşıyor", s.name())));
                default -> { }
            }
        }
        for (var c : checkups) {
            if (c.status().equals("due")) todos.add(new Todo("caution", tr("{0} kontrolünün zamanı geldi", trOf(TESTS.get(c.test())))));
        }
        if (card.equals("expired")) todos.add(new Todo("stop", tr("Acil durum kartındaki planın süresi geçti; yeni planı alıp kartı güncelleyin")));
        if (card.equals("soon")) todos.add(new Todo("caution", tr("Acil durum kartındaki planın süresi yaklaşıyor")));
        todos.addAll(others);
        // Aynı malzemenin iki kutusu aynı satırı iki kez yazmasın.
        return todos.stream().distinct().sorted(Comparator.comparing(t -> LEVELS.indexOf(t.level()))).toList();
    }

    /** Yalnız gelecektekiler, zaman sırasında. Zamanı geçen iş todos listesindedir. */
    private static List<Reminder> reminders(List<CareRecord> records, List<Device> devices, List<Supply> supplies, List<Checkup> checkups, Ketone ketone,
            Card card, List<Trip> trips, Instant now) {
        var result = new ArrayList<Reminder>();
        // Keton gece de ölçülür; öbürleri gündüze alınır.
        if (ketone != null && !ketone.advice().level().equals("ok")) {
            result.add(new Reminder("ketone", CareRules.iso(CareRules.instant(ketone.at()).plus(KETONE_REPEAT)), tr("Ketonu yeniden ölçün"),
                    tr("Son ölçüm {0} mmol/L idi, üzerinden 2 saat geçti. Şekere de bakın.", number(ketone.ketoneMmolL()))));
        }
        for (var d : devices) {
            if (d.dueAt() == null) continue;
            result.add(new Reminder("device-" + d.item(), CareRules.iso(daytime(CareRules.instant(d.dueAt()))), tr("{0} değişim zamanı", trOf(ITEMS.get(d.item()))),
                    tr("Değiştirince Bakım bölümüne kaydedin.")));
        }
        for (var s : supplies) {
            // Aynı parçanın kutuları tek stoktur; bir kez hatırlatılır.
            var first = supplies.stream().filter(o -> s.item() != null && s.item().equals(o.item())).findFirst();
            if (first.isPresent() && first.get() == s) lowStockDay(records, s, CareSupplies.total(supplies, s)).ifPresent(day -> result.add(new Reminder("stock-" + s.recordId(), morning(day), tr("{0} azalıyor", s.name()),
                    tr("Kalan yaklaşık {0} günden az yetecek. Yenisini alın.", LOW_STOCK_DAYS))));
            if (s.expires() == null || s.remaining() == 0) continue;
            Stream.of(NOTICE_DAYS, LAST_NOTICE_DAYS).filter(days -> CareRules.instant(morning(s.expires().minusDays(days))).isAfter(now)).findFirst()
                    .ifPresent(days -> result.add(new Reminder("expiry-" + s.recordId(), morning(s.expires().minusDays(days)), tr("{0} son kullanma tarihi", s.name()),
                            tr("{0} gün sonra doluyor. Yenisini alın.", days))));
        }
        for (var c : checkups) {
            if (c.next() == null) continue;
            result.add(new Reminder("checkup-" + c.test(), morning(c.next().minusDays(LAST_NOTICE_DAYS)), tr("{0} kontrolü yaklaşıyor", trOf(TESTS.get(c.test()))),
                    tr("{0} gün sonra zamanı geliyor. Randevu alın.", LAST_NOTICE_DAYS)));
        }
        if (card != null && card.validUntil() != null) {
            Stream.of(NOTICE_DAYS, LAST_NOTICE_DAYS).filter(days -> CareRules.instant(morning(card.validUntil().minusDays(days))).isAfter(now)).findFirst()
                    .ifPresent(days -> result.add(new Reminder("card", morning(card.validUntil().minusDays(days)), tr("Acil durum kartını yenileyin"),
                            tr("Karttaki planın süresi {0} gün sonra doluyor.", days))));
        }
        result.addAll(Trips.reminders(trips));
        return result.stream().filter(r -> CareRules.instant(r.at()).isAfter(now)).sorted(Comparator.comparing((Reminder r) -> CareRules.instant(r.at())).thenComparing(Reminder::id)).toList();
    }

    /** Değişimler zamanında yapılırsa kalan malzemenin iki haftadan azına ineceği gün. */
    private static Optional<LocalDate> lowStockDay(List<CareRecord> records, Supply s, int total) {
        return lastChange(records, s.item()).filter(c -> total * c.lastsDays() >= LOW_STOCK_DAYS).map(c -> {
            var changes = total - (LOW_STOCK_DAYS - 1) / c.lastsDays();
            return CareRules.day(c.at()).plusDays((long) changes * c.lastsDays());
        });
    }

    /** 22:00 ile 08:00 arasına düşen iş, uykuya kalmadan önceki akşam 20:00'de hatırlatılır. */
    private static Instant daytime(Instant due) {
        var local = due.atOffset(CareRules.TURKEY);
        if (local.getHour() >= 8 && local.getHour() < 22) return due;
        var day = local.getHour() < 8 ? local.toLocalDate().minusDays(1) : local.toLocalDate();
        return day.atTime(20, 0).toInstant(CareRules.TURKEY);
    }

    static String morning(LocalDate day) {
        return CareRules.iso(day.atTime(10, 0).toInstant(CareRules.TURKEY));
    }

    private static String number(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString().replace(".", Texts.decimal());
    }

    private static Instant instant(CareRecord r) {
        return CareRules.instant(r.at());
    }

    private static Map<String, String> ordered(String... pairs) {
        var map = new LinkedHashMap<String, String>();
        for (var i = 0; i < pairs.length; i += 2) map.put(pairs[i], pairs[i + 1]);
        return Collections.unmodifiableMap(map);
    }
}
