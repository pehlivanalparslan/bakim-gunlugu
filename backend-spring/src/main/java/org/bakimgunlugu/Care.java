package org.bakimgunlugu;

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
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Bakım bölümü: cihaz değişimleri, malzeme, keton, egzersiz, kontroller ve acil durum kartı. */
@Component
class Care {
    /** Değişimi izlenen parçalar ve uyarı metnindeki adları. */
    static final Map<String, String> ITEMS = ordered("sensor", "Sensör", "set", "İnfüzyon seti", "reservoir", "Rezervuar", "battery", "Pompa pili");
    static final Set<String> ON_BODY = Set.of("sensor", "set");
    static final List<String> SITES = List.of("abdomenLeft", "abdomenRight", "thighLeft", "thighRight", "armLeft", "armRight", "buttockLeft", "buttockRight");
    static final Map<String, String> TESTS = ordered("hba1c", "HbA1c", "kidney", "İdrarda albümin (böbrek)", "nerve", "Ayak ve sinir muayenesi",
            "thyroid", "Tiroit", "celiac", "Çölyak", "eye", "Göz dibi", "lipid", "Kan yağları");
    /** Yaygın aralıklar (ay). Kullanıcı kayıtta değiştirebilir; ilk kontrolün zamanı yaşa ve tanı süresine bağlıdır. */
    private static final Map<String, Integer> DEFAULT_MONTHS =
            Map.of("hba1c", 3, "kidney", 12, "nerve", 12, "thyroid", 24, "celiac", 24, "eye", 24, "lipid", 36);

    private static final List<String> LEVELS = List.of("emergency", "stop", "caution");
    private static final String CARD_ID = "card";
    private static final Duration SOON = Duration.ofHours(24);
    private static final Duration WATCH = Duration.ofHours(24);
    private static final Duration KETONE_REPEAT = Duration.ofHours(2);
    private static final int LOW_STOCK_DAYS = 14;
    private static final int LOW_STOCK_COUNT = 2;
    private static final int NOTICE_DAYS = 30;
    private static final int LAST_NOTICE_DAYS = 7;

    private record Sample(Card card, List<CareRecord> records) {}

    private final JdbcClient db;
    private final Seal seal;
    private final JsonMapper json;
    private final HealthFile health;
    private final Sample sample;

    Care(JdbcClient db, Seal seal, JsonMapper json, HealthFile health, Mode mode) throws IOException {
        this.db = db;
        this.seal = seal;
        this.json = json;
        this.health = health;
        sample = mode.personal() ? new Sample(null, List.of()) : readSample();
    }

    private Sample readSample() throws IOException {
        try (var in = new ClassPathResource("sample-care.json").getInputStream()) {
            return json.readValue(in, Sample.class);
        }
    }

    void save(UUID id, CareInput input) {
        store(id.toString(), input.record(id.toString()));
    }

    void delete(UUID id) {
        db.sql("DELETE FROM sealed_care WHERE id = :id").param("id", id.toString()).update();
    }

    void saveCard(Card card) {
        store(CARD_ID, card);
    }

    // Ek veri "care/" ile başlar: içerik günlük kayıtlarının tablosuna taşınamaz.
    private void store(String id, Object value) {
        db.sql("INSERT INTO sealed_care (id, payload) VALUES (:id, :payload) ON CONFLICT (id) DO UPDATE SET payload = excluded.payload")
                .param("id", id).param("payload", seal.close("care/" + id, json.writeValueAsBytes(value))).update();
    }

    private <T> List<T> read(String where, Class<T> type) {
        return db.sql("SELECT id, payload FROM sealed_care WHERE " + where).param("card", CARD_ID)
                .query((row, n) -> json.readValue(seal.open("care/" + row.getString("id"), row.getBytes("payload")), type)).list();
    }

    CareView view(Instant now) {
        var records = new ArrayList<>(sample.records());
        records.addAll(read("id <> :card", CareRecord.class));
        var card = read("id = :card", Card.class).stream().findFirst().orElse(sample.card());
        var today = now.atOffset(CareRules.TURKEY).toLocalDate();
        return view(records, card, health.todos(today, card == null ? null : card.weightKg()), now);
    }

    /** healthTodos: belgelerden ve sağlık verilerinden gelen işler. */
    static CareView view(List<CareRecord> all, Card card, List<Todo> healthTodos, Instant now) {
        var records = all.stream().sorted(Comparator.comparing((CareRecord r) -> instant(r)).reversed().thenComparing(CareRecord::id)).toList();
        var today = now.atOffset(CareRules.TURKEY).toLocalDate();
        var devices = ITEMS.keySet().stream().map(item -> device(records, item, now)).toList();
        var supplies = records.stream().filter(r -> r.kind().equals("supply")).map(r -> supply(records, r, today)).toList();
        var checkups = TESTS.keySet().stream().map(test -> checkup(records, test, today)).toList();
        var sites = SITES.stream().map(site -> new Site(site, records.stream().filter(r -> site.equals(r.site()))
                .findFirst().map(CareRecord::at).orElse(null))).toList();
        var ketone = records.stream().filter(r -> r.kind().equals("ketone")).findFirst()
                .filter(r -> instant(r).isAfter(now.minus(WATCH))).map(r -> ketone(r, now)).orElse(null);
        var watch = records.stream().filter(r -> r.kind().equals("exercise"))
                .map(r -> instant(r).plus(Duration.ofMinutes(r.minutes())).plus(WATCH)).max(Comparator.naturalOrder())
                .filter(until -> until.isAfter(now)).map(CareRules::iso).orElse(null);
        return new CareView(CareRules.iso(now), todos(devices, supplies, checkups, ketone, watch, healthTodos), devices, sites, nextSite(sites, devices), supplies,
                checkups, ketone, watch, new CardView(card, CareAdvice.card(card == null ? null : card.weightKg())), records,
                reminders(records, devices, supplies, checkups, ketone, now));
    }

    private static Device device(List<CareRecord> records, String item, Instant now) {
        return lastChange(records, item).map(r -> {
            var due = instant(r).plus(Duration.ofDays(r.lastsDays()));
            var status = !due.isAfter(now) ? "due" : !due.isAfter(now.plus(SOON)) ? "soon" : "ok";
            return new Device(item, r.id(), r.at(), CareRules.iso(due), r.site(), status);
        }).orElse(new Device(item, null, null, null, null, "unrecorded"));
    }

    private static Optional<CareRecord> lastChange(List<CareRecord> records, String item) {
        return records.stream().filter(r -> r.kind().equals("change") && item.equals(r.item())).findFirst();
    }

    /** Daha önce kullanılan bölgelerden en uzun süredir dinleneni; şu an takılı olan bölge önerilmez. */
    private static String nextSite(List<Site> sites, List<Device> devices) {
        var inUse = devices.stream().map(Device::site).filter(Objects::nonNull).toList();
        return sites.stream().filter(s -> s.lastUsedAt() != null && !inUse.contains(s.site()))
                .min(Comparator.comparing(s -> CareRules.instant(s.lastUsedAt()))).map(Site::site).orElse(null);
    }

    /** Sayımdan sonra kaydedilen her değişim stoktan bir adet düşer. */
    private static Supply supply(List<CareRecord> records, CareRecord r, LocalDate today) {
        var used = r.item() == null ? 0 : records.stream()
                .filter(c -> c.kind().equals("change") && r.item().equals(c.item()) && instant(c).isAfter(instant(r))).count();
        var remaining = (int) Math.max(0, r.count() - used);
        var daysLeft = r.item() == null ? null : lastChange(records, r.item()).map(c -> remaining * c.lastsDays()).orElse(null);
        var status = r.expires() != null && r.expires().isBefore(today) ? "expired"
                : remaining == 0 ? "out"
                : daysLeft != null ? daysLeft < LOW_STOCK_DAYS ? "low" : expiry(r, today)
                : r.item() != null && remaining <= LOW_STOCK_COUNT ? "low" : expiry(r, today);
        return new Supply(r.id(), r.name(), r.item(), remaining, daysLeft, r.expires(), status);
    }

    private static String expiry(CareRecord r, LocalDate today) {
        return r.expires() != null && !r.expires().isAfter(today.plusDays(NOTICE_DAYS)) ? "expiring" : "ok";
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
    private static List<Todo> todos(List<Device> devices, List<Supply> supplies, List<Checkup> checkups, Ketone ketone, String watch, List<Todo> health) {
        var todos = new ArrayList<Todo>();
        if (ketone != null && !ketone.advice().level().equals("ok")) {
            todos.add(new Todo(ketone.advice().level(), "Keton " + number(ketone.ketoneMmolL()) + " mmol/L: " + ketone.advice().title()
                    + (ketone.remeasureDue() ? ". Ölçümün üzerinden 2 saat geçti, yeniden ölçün" : "")));
        }
        for (var d : devices) {
            if (d.status().equals("due")) todos.add(new Todo("stop", ITEMS.get(d.item()) + " değişim zamanı geçti"));
            if (d.status().equals("soon")) todos.add(new Todo("caution", ITEMS.get(d.item()) + " 24 saat içinde değişmeli"));
        }
        if (watch != null) todos.add(new Todo("caution", "Egzersiz sonrası şeker geç düşebilir; gece de kontrol edin"));
        for (var s : supplies) {
            switch (s.status()) {
                case "expired" -> todos.add(new Todo("stop", s.name() + ": son kullanma tarihi geçti"));
                case "out" -> todos.add(new Todo("stop", s.name() + ": bitti"));
                case "low" -> todos.add(new Todo("caution", s.name() + ": " + s.remaining() + " adet kaldı"));
                case "expiring" -> todos.add(new Todo("caution", s.name() + ": son kullanma tarihi yaklaşıyor"));
                default -> { }
            }
        }
        for (var c : checkups) {
            if (c.status().equals("due")) todos.add(new Todo("caution", TESTS.get(c.test()) + " kontrolünün zamanı geldi"));
        }
        todos.addAll(health);
        todos.sort(Comparator.comparing(t -> LEVELS.indexOf(t.level())));
        return todos;
    }

    /** Yalnız gelecektekiler, zaman sırasında. Zamanı geçen iş todos listesindedir. */
    private static List<Reminder> reminders(List<CareRecord> records, List<Device> devices, List<Supply> supplies, List<Checkup> checkups, Ketone ketone, Instant now) {
        var result = new ArrayList<Reminder>();
        // Keton gece de ölçülür; öbürleri gündüze alınır.
        if (ketone != null && !ketone.advice().level().equals("ok")) {
            result.add(new Reminder("ketone", CareRules.iso(CareRules.instant(ketone.at()).plus(KETONE_REPEAT)), "Ketonu yeniden ölçün",
                    "Son ölçüm " + number(ketone.ketoneMmolL()) + " mmol/L idi, üzerinden 2 saat geçti. Şekere de bakın."));
        }
        for (var d : devices) {
            if (d.dueAt() == null) continue;
            result.add(new Reminder("device-" + d.item(), CareRules.iso(daytime(CareRules.instant(d.dueAt()))), ITEMS.get(d.item()) + " değişim zamanı",
                    "Değiştirince Bakım bölümüne kaydedin."));
        }
        for (var s : supplies) {
            lowStockDay(records, s).ifPresent(day -> result.add(new Reminder("stock-" + s.recordId(), morning(day), s.name() + " azalıyor",
                    "Kalan yaklaşık " + LOW_STOCK_DAYS + " günden az yetecek. Yenisini alın.")));
            if (s.expires() == null || s.remaining() == 0) continue;
            Stream.of(NOTICE_DAYS, LAST_NOTICE_DAYS).filter(days -> CareRules.instant(morning(s.expires().minusDays(days))).isAfter(now)).findFirst()
                    .ifPresent(days -> result.add(new Reminder("expiry-" + s.recordId(), morning(s.expires().minusDays(days)), s.name() + " son kullanma tarihi",
                            days + " gün sonra doluyor. Yenisini alın.")));
        }
        for (var c : checkups) {
            if (c.next() == null) continue;
            result.add(new Reminder("checkup-" + c.test(), morning(c.next().minusDays(LAST_NOTICE_DAYS)), TESTS.get(c.test()) + " kontrolü yaklaşıyor",
                    LAST_NOTICE_DAYS + " gün sonra zamanı geliyor. Randevu alın."));
        }
        return result.stream().filter(r -> CareRules.instant(r.at()).isAfter(now)).sorted(Comparator.comparing((Reminder r) -> CareRules.instant(r.at())).thenComparing(Reminder::id)).toList();
    }

    /** Değişimler zamanında yapılırsa kalan malzemenin iki haftadan azına ineceği gün. */
    private static Optional<LocalDate> lowStockDay(List<CareRecord> records, Supply s) {
        if (s.item() == null || s.daysLeft() == null || s.daysLeft() < LOW_STOCK_DAYS) return Optional.empty();
        return lastChange(records, s.item()).map(c -> {
            var changes = s.remaining() - (LOW_STOCK_DAYS - 1) / c.lastsDays();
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

    private static String morning(LocalDate day) {
        return CareRules.iso(day.atTime(10, 0).toInstant(CareRules.TURKEY));
    }

    private static String number(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString().replace('.', ',');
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
