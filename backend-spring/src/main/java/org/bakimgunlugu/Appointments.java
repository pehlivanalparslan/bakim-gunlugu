package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;
import static org.bakimgunlugu.Texts.trKey;
import static org.bakimgunlugu.Texts.trOf;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.bakimgunlugu.CareModel.Reminder;
import org.bakimgunlugu.Plan.Feature;
import org.bakimgunlugu.Professionals.Professional;
import org.bakimgunlugu.VisitSummary.Section;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Doktor, hemşire ve diyetisyen randevuları. Kapalı gelir ve yalnız uydurma uzmanlarla çalışır (Professionals).
 * Randevu günlükte şifreli durur; bir saatin iki aileye verilmemesi için dolu saatler sunucunun ortak tablosundadır.
 * Hangi kaydın ne kadar süre görüneceğini kişi seçer, istediği an bitirir; süresi dolan veya iptal edilen paylaşım hiçbir şey vermez.
 */
@Component
class Appointments {
    /** Bilgilendirme ve onay metninin sürümü. Metin değişince artırılır. */
    static final String TEXTS = "taslak-2027-01-02";
    /** Uzman hazırlanabilsin diye paylaşım randevudan bu kadar önce açılır. */
    static final Duration OPENS_BEFORE = Duration.ofDays(1);
    static final Duration JOIN_BEFORE = Duration.ofMinutes(10);
    private static final Duration SOON = Duration.ofMinutes(15);
    private static final int MAX_UPCOMING = 3;
    private static final int MAX_REASON = 500;
    private static final String SHARED = "appointments";
    /** Görüşme bitince paylaşımın süreceği gün sayısı. */
    private static final Map<String, Keep> KEEPS = new LinkedHashMap<>();

    private record Keep(String name, int days) {}

    static {
        KEEPS.put("visit", new Keep(trKey("Görüşme bitince kapansın"), 0));
        KEEPS.put("day", new Keep(trKey("Görüşmeden sonra 1 gün"), 1));
        KEEPS.put("week", new Keep(trKey("Görüşmeden sonra 7 gün"), 7));
        KEEPS.put("month", new Keep(trKey("Görüşmeden sonra 30 gün"), 30));
    }

    /** parts boşsa hiçbir kayıt paylaşılmaz. consent: seçilen kayıtların gösterilmesine açık onay. */
    record SharingInput(List<String> parts, Integer days, String keep, boolean consent) {}

    /** informed: bilgilendirme okundu. notEmergency: durum acil değil. version: okunan metnin sürümü. */
    record Booking(String professional, String visit, OffsetDateTime startsAt, String reason, boolean informed, boolean notEmergency, String version, SharingInput sharing) {}

    private record Sharing(List<String> parts, int days, String keep, String opensAt, String until, String givenBy, String givenAt, String version, String stoppedAt) {
        boolean open(Instant now) {
            return stoppedAt == null && !now.isBefore(CareRules.instant(opensAt)) && now.isBefore(CareRules.instant(until));
        }

        Sharing stopped(Instant now) {
            return stoppedAt != null ? this : new Sharing(parts, days, keep, opensAt, until, givenBy, givenAt, version, CareRules.iso(now));
        }
    }

    private record Stored(String id, Professional professional, String visit, String startsAt, String endsAt, String reason, String bookedBy, String bookedAt, String version, Sharing sharing,
            String cancelledAt) {
        Instant starts() {
            return CareRules.instant(startsAt);
        }

        Instant ends() {
            return CareRules.instant(endsAt);
        }

        Stored with(Sharing next, String cancelled) {
            return new Stored(id, professional, visit, startsAt, endsAt, reason, bookedBy, bookedAt, version, next, cancelled);
        }
    }

    record Option(String code, String name) {}

    record PartView(String code, String name, String description, boolean allowed) {}

    /** lines görüntülü görüşmenin, inPerson yüz yüze randevunun bilgilendirmesidir. */
    record Notice(String version, List<String> lines, List<String> inPerson) {}

    /** open: uzman şu anda görebilir. ended: süresi doldu veya durduruldu. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record SharingView(List<String> parts, List<String> names, int days, String keep, String opensAt, String until, boolean open, boolean ended, String givenBy) {}

    /** state: upcoming, joinable, past veya cancelled. joinFrom yalnız görüntülü görüşmede vardır. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record View(String id, Professionals.View professional, String visit, String startsAt, String endsAt, String state, String joinFrom, String reason, String bookedBy, SharingView sharing) {}

    /** enabled false ise başka alan yoktur. needsPlan: görüntülü görüşme bu günlüğün paketinde yok. mayBook: kişi randevu alabilir ve paylaşımı yönetebilir. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record AppointmentsView(boolean enabled, Boolean sample, String now, Boolean mayBook, Boolean needsPlan, String emergency, Notice notice, List<Option> kinds, List<PartView> parts, List<Integer> days,
            List<Option> keeps, List<View> appointments) {}

    record Shared(boolean open, List<Section> sections) {}

    /** sample: karşıda kimse yoktur, bağlantı kurulmaz. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Call(boolean sample, String url, String ticket, String endsAt) {}

    private final Professionals professionals;
    private final SharedRecords records;
    private final VideoCalls video;
    private final Plans plans;
    private final CurrentDiary current;
    private final SharedState shared;
    private final Seal seal;
    private final JsonMapper json;
    private final Clock clock;
    private final JdbcClient db;
    private final JdbcClient server;

    Appointments(JdbcClient db, DataSource main, Professionals professionals, SharedRecords records, VideoCalls video, Plans plans, CurrentDiary current, SharedState shared, Seal seal, JsonMapper json,
            Clock clock) {
        this.db = db;
        server = JdbcClient.create(main);
        this.professionals = professionals;
        this.records = records;
        this.video = video;
        this.plans = plans;
        this.current = current;
        this.shared = shared;
        this.seal = seal;
        this.json = json;
        this.clock = clock;
    }

    // Görme

    AppointmentsView view(Person person) {
        if (!professionals.enabled()) return new AppointmentsView(false, null, null, null, null, null, null, null, null, null, null, null);
        var now = now();
        // Yaklaşanlar yakından uzağa, sonra geçmiş ve iptaller yeniden eskiye.
        var upcoming = all().stream().filter(a -> upcoming(a, now)).sorted(Comparator.comparing(Stored::starts));
        var others = all().stream().filter(a -> !upcoming(a, now)).sorted(Comparator.comparing(Stored::starts).reversed());
        return new AppointmentsView(true, true, CareRules.iso(now), person.may(Permission.SHARING), plans.lacks(Feature.APPOINTMENTS), emergency(), new Notice(TEXTS, notice(), inPersonNotice()),
                Professionals.KINDS.entrySet().stream().map(k -> new Option(k.getKey(), trOf(k.getValue()))).toList(),
                SharedRecords.PARTS.entrySet().stream().map(p -> new PartView(p.getKey(), trOf(p.getValue().name()), SharedRecords.description(p.getValue()), may(person, p.getKey()))).toList(),
                SharedRecords.DAYS, KEEPS.entrySet().stream().map(k -> new Option(k.getKey(), trOf(k.getValue().name()))).toList(), Stream.concat(upcoming, others).map(a -> view(a, now)).toList());
    }

    private static String emergency() {
        return tr("Bu bölüm acil durumlar için değildir. Bilinç kaybı, nöbet, düzelmeyen düşük şeker, kusmayla birlikte yüksek keton veya nefes darlığında 112'yi arayın, randevu beklemeyin.");
    }

    /** Uzaktan Sağlık Hizmetlerinin Sunumu Hakkında Yönetmelik madde 9 ve 11'deki bilgilendirme; hukukçu onayı alınmamış taslaktır. */
    private static List<String> notice() {
        return List.of(tr("Uzmanın adı ve alanı randevuda yazar. Siz ve uzman aynı yerde olmazsınız; görüşme yüz yüze muayenenin yerini tutmaz."),
                tr("Süren tedavinizi bu görüşmeye dayanarak kendiliğinizden bırakmayın."),
                tr("Uzman gerekli görürse sizi yüz yüze muayeneye yönlendirir."),
                tr("Kamera ve mikrofon izni istenir. Görüntü veya ses gelmezse görüşme başlamaz veya sürmez."),
                tr("Görüşme kaydedilmez. Siz de karşı tarafın onayı olmadan kaydetmeyin."),
                tr("Yanınızda görüşmeyi gören veya duyan başka biri varsa uzmana söyleyin."),
                tr("Uzman kimliğinizi sorabilir. İki taraf da görüşmeyi istediği an bitirebilir."));
    }

    /** Yüz yüze randevuda uygulama yalnız saati tutar; muayene, ücret ve kayıt kurumundur. */
    private static List<String> inPersonNotice() {
        return List.of(tr("Muayene, seçtiğiniz kurumda yüz yüze yapılır. Uygulamadan görüşmeye katılınmaz."),
                tr("Ücreti, sigortanızın geçip geçmediğini ve hangi belgelerin gerektiğini gitmeden önce kuruma sorun."),
                tr("Kimliğinizi, kullandığınız ilaçları ve cihazları yanınızda götürün."),
                tr("Gidemeyecekseniz randevuyu iptal edin; saat başkasına açılır."));
    }

    List<Professionals.View> offered(String visit) {
        requireEnabled();
        if (!List.of(Professionals.ONLINE, Professionals.IN_PERSON).contains(visit)) throw bad(tr("Görüşme türü geçersiz"));
        var now = now();
        var taken = taken();
        return professionals.offering(visit).stream().map(p -> Professionals.View.of(p, free(p, taken, now))).toList();
    }

    private static List<Instant> free(Professional p, Map<String, List<Instant>> taken, Instant now) {
        var busy = taken.getOrDefault(p.id(), List.of());
        return Professionals.slots(p, now).stream().filter(s -> !busy.contains(s)).toList();
    }

    /** Uzmana göre dolu saatler. Tek günlüklü sunucuda başka aile yoktur. */
    private Map<String, List<Instant>> taken() {
        if (!current.many()) {
            return all().stream().filter(a -> a.cancelledAt() == null).collect(Collectors.groupingBy(a -> a.professional().id(), Collectors.mapping(Stored::starts, Collectors.toList())));
        }
        record Slot(String professional, Instant starts) {}
        return server.sql("SELECT professional, starts FROM server_slot WHERE starts >= :now").param("now", clock.millis())
                .query((r, n) -> new Slot(r.getString("professional"), Instant.ofEpochMilli(r.getLong("starts")))).list().stream()
                .collect(Collectors.groupingBy(Slot::professional, Collectors.mapping(Slot::starts, Collectors.toList())));
    }

    private static boolean upcoming(Stored a, Instant now) {
        return a.cancelledAt() == null && now.isBefore(a.ends());
    }

    private View view(Stored a, Instant now) {
        var online = a.visit().equals(Professionals.ONLINE);
        var state = a.cancelledAt() != null ? "cancelled" : !now.isBefore(a.ends()) ? "past" : online && !now.isBefore(a.starts().minus(JOIN_BEFORE)) ? "joinable" : "upcoming";
        var s = a.sharing();
        var sharing = s == null ? null : new SharingView(s.parts(), s.parts().stream().map(p -> trOf(SharedRecords.PARTS.get(p).name())).toList(), s.days(), s.keep(), s.opensAt(), s.until(),
                s.open(now), s.stoppedAt() != null || !now.isBefore(CareRules.instant(s.until())), s.givenBy());
        return new View(a.id(), Professionals.View.of(a.professional(), null), a.visit(), a.startsAt(), a.endsAt(), state, online ? CareRules.iso(a.starts().minus(JOIN_BEFORE)) : null, a.reason(), a.bookedBy(), sharing);
    }

    // Randevu

    /** Aynı kimlikle yinelenen istek ikinci randevu oluşturmaz. */
    void book(Person person, UUID uuid, Booking input) {
        requireEnabled();
        var id = uuid.toString();
        if (input.professional() == null || input.visit() == null || input.startsAt() == null) throw bad(tr("Uzman, görüşme türü ve saat seçilmeli"));
        var starts = input.startsAt().toInstant();
        if (repeated(id, input, starts)) return;
        // Paketi biten kişi aldığı randevuyu görür, katılır ve iptal eder; yalnız yenisini alamaz.
        if (input.visit().equals(Professionals.ONLINE)) plans.require(Feature.APPOINTMENTS);
        if (!input.notEmergency()) throw bad(tr("Randevu almadan önce durumun acil olmadığını onaylayın. Acil durumda 112'yi arayın"));
        if (!input.informed()) throw bad(tr("Bilgilendirmeyi okuyup onaylayın"));
        checkVersion(input.version());
        if (input.reason() != null && input.reason().length() > MAX_REASON) throw bad(tr("Not en çok {0} karakter olabilir", MAX_REASON));
        var now = now();
        var professional = professionals.find(input.professional()).filter(p -> p.visits().contains(input.visit())).orElseThrow(() -> bad(tr("Bu uzman bu görüşmeyi yapmıyor")));
        if (!Professionals.slots(professional, now).contains(starts)) throw conflict(tr("Bu saat artık seçilemiyor. Başka bir saat seçin"));
        var ends = starts.plus(Duration.ofMinutes(professional.minutes()));
        var stored = new Stored(id, professional.kept(), input.visit(), CareRules.iso(starts), CareRules.iso(ends), input.reason() == null || input.reason().isBlank() ? null : input.reason().strip(),
                person.name(), CareRules.iso(now), TEXTS, sharing(person, input.sharing(), starts, ends, now), null);
        // Saat önce alınır; randevu yazılamazsa geri verilir.
        if (!reserve(professional.id(), starts, id)) throw conflict(tr("Bu saat az önce doldu. Başka bir saat seçin"));
        try {
            shared.change(SHARED, previous -> {
                if (repeated(id, input, starts)) return null;
                var others = all().stream().filter(a -> upcoming(a, now)).toList();
                if (!current.many() && others.stream().anyMatch(a -> a.professional().id().equals(professional.id()) && a.starts().equals(starts))) throw conflict(tr("Bu saat az önce doldu. Başka bir saat seçin"));
                if (others.stream().anyMatch(a -> a.starts().isBefore(ends) && starts.isBefore(a.ends()))) throw conflict(tr("Bu saatte başka bir randevunuz var"));
                if (others.size() >= MAX_UPCOMING) throw conflict(tr("Aynı anda en çok {0} yaklaşan randevu olabilir", MAX_UPCOMING));
                save(stored);
                return null;
            });
        } catch (RuntimeException e) {
            // Aynı istek iki kez aynı anda geldiyse saat, yazılmış randevunundur.
            if (find(id).isEmpty()) release(id);
            throw e;
        }
    }

    private boolean repeated(String id, Booking input, Instant starts) {
        var old = find(id);
        if (old.isEmpty()) return false;
        if (old.get().professional().id().equals(input.professional()) && old.get().starts().equals(starts) && old.get().visit().equals(input.visit()) && old.get().cancelledAt() == null) return true;
        throw conflict(tr("Bu kimlikle başka bir randevu var"));
    }

    private boolean reserve(String professional, Instant starts, String id) {
        if (!current.many()) return true;
        server.sql("INSERT INTO server_slot (professional, starts, diary, appointment) VALUES (:professional, :starts, :diary, :id) ON CONFLICT (professional, starts) DO NOTHING")
                .param("professional", professional).param("starts", starts.toEpochMilli()).param("diary", current.id()).param("id", id).update();
        return server.sql("SELECT COUNT(*) FROM server_slot WHERE professional = :professional AND starts = :starts AND diary = :diary AND appointment = :id")
                .param("professional", professional).param("starts", starts.toEpochMilli()).param("diary", current.id()).param("id", id).query(Integer.class).single() == 1;
    }

    private void release(String id) {
        if (current.many()) server.sql("DELETE FROM server_slot WHERE diary = :diary AND appointment = :id").param("diary", current.id()).param("id", id).update();
    }

    /** İptal paylaşımı da bitirir. Yinelenebilir; saatin geri verilmesi yarıda kaldıysa ikinci istek tamamlar. */
    void cancel(UUID uuid) {
        requireEnabled();
        var now = now();
        change(uuid, a -> {
            if (a.cancelledAt() != null) return a;
            if (!now.isBefore(a.starts())) throw conflict(tr("Başlamış veya geçmiş randevu iptal edilemez"));
            return a.with(a.sharing() == null ? null : a.sharing().stopped(now), CareRules.iso(now));
        });
        release(uuid.toString());
    }

    // Kayıt paylaşma

    void share(Person person, UUID uuid, SharingInput input) {
        requireEnabled();
        var now = now();
        change(uuid, a -> {
            if (!upcoming(a, now)) throw conflict(tr("Geçmiş veya iptal edilmiş randevuda paylaşım değiştirilemez"));
            return a.with(sharing(person, input, a.starts(), a.ends(), now), null);
        });
    }

    /** Görüşme geçmiş olsa da durdurulabilir. */
    void stopSharing(UUID uuid) {
        requireEnabled();
        change(uuid, a -> a.sharing() == null ? a : a.with(a.sharing().stopped(now()), a.cancelledAt()));
    }

    private static Sharing sharing(Person person, SharingInput input, Instant starts, Instant ends, Instant now) {
        if (input == null || input.parts() == null || input.parts().isEmpty()) return null;
        checkParts(person, input.parts(), input.days());
        var keep = KEEPS.get(input.keep());
        if (keep == null) throw bad(tr("Paylaşımın ne zaman biteceğini seçin"));
        if (!input.consent()) throw bad(tr("Kayıtların uzmana gösterilmesini onaylayın veya hiçbir kaydı seçmeyin"));
        return new Sharing(SharedRecords.PARTS.keySet().stream().filter(input.parts()::contains).toList(), input.days(), input.keep(), CareRules.iso(starts.minus(OPENS_BEFORE)),
                CareRules.iso(ends.plus(Duration.ofDays(keep.days()))), person.name(), CareRules.iso(now), TEXTS, null);
    }

    private static void checkParts(Person person, List<String> parts, Integer days) {
        if (parts == null || !SharedRecords.PARTS.keySet().containsAll(parts)) throw bad(tr("Paylaşılacak bölüm geçersiz"));
        if (days == null || !SharedRecords.DAYS.contains(days)) throw bad(tr("Paylaşılan dönem 7, 14, 30 veya 90 gün olabilir"));
        // Kişi kendisinin göremediği kaydı başkasına gösteremez.
        if (!parts.stream().allMatch(p -> may(person, p))) throw new ResponseStatusException(HttpStatus.FORBIDDEN, tr("Göremediğiniz kayıtları paylaşamazsınız"));
    }

    private static boolean may(Person person, String part) {
        return person.may(SharedRecords.PARTS.get(part).needs().toArray(Permission[]::new));
    }

    /** Onaydan önce, uzmanın göreceğinin aynısı. Hiçbir şey saklanmaz. */
    Shared preview(Person person, SharingInput input) {
        requireEnabled();
        checkParts(person, input.parts(), input.days());
        return new Shared(false, records.of(input.parts(), input.days(), now()));
    }

    /** Uzmanın bu randevu için şu anda görebildiği. Paylaşım açık değilse boştur. */
    Shared visible(Person person, UUID uuid) {
        requireEnabled();
        var sharing = require(uuid).sharing();
        var now = now();
        if (sharing == null || !sharing.open(now)) return new Shared(false, List.of());
        checkParts(person, sharing.parts(), sharing.days());
        return new Shared(true, records.of(sharing.parts(), sharing.days(), now));
    }

    // Görüşme

    Call join(Person person, UUID uuid) {
        requireEnabled();
        var a = require(uuid);
        var now = now();
        if (!a.visit().equals(Professionals.ONLINE)) throw conflict(tr("Bu randevu yüz yüzedir"));
        if (!upcoming(a, now)) throw conflict(tr("Bu görüşme bitti veya iptal edildi"));
        if (now.isBefore(a.starts().minus(JOIN_BEFORE))) throw conflict(tr("Görüşmeye başlamasına {0} dakika kala katılabilirsiniz", JOIN_BEFORE.toMinutes()));
        if (!video.ready()) return new Call(true, null, null, a.endsAt());
        var ticket = video.ticket(seal.id("visit-room/" + a.id()), seal.id("visit-person/" + a.id() + "/" + person.id()), person.name());
        return new Call(false, ticket.url(), ticket.ticket(), a.endsAt());
    }

    /** Telefonlar bunları bakım hatırlatmalarıyla birlikte kurar. */
    List<Reminder> reminders(Person person, Instant now) {
        if (!professionals.enabled() || !person.may(Permission.SHARING) && !person.may(Permission.HEALTH)) return List.of();
        var reminders = new ArrayList<Reminder>();
        for (var a : all()) {
            if (a.cancelledAt() != null) continue;
            var who = a.professional().name().shown();
            var time = DateTimeFormatter.ofPattern("HH:mm").format(a.starts().atOffset(CareRules.TURKEY));
            reminders.add(new Reminder("visit-day-" + a.id(), CareRules.iso(a.starts().minus(Duration.ofDays(1))), tr("Yarın randevunuz var"), tr("{0}, saat {1}. Paylaştığınız kayıtları ve sorularınızı gözden geçirin.", who, time)));
            reminders.add(new Reminder("visit-soon-" + a.id(), CareRules.iso(a.starts().minus(SOON)), tr("Randevunuz {0} dakika sonra", SOON.toMinutes()), tr("{0}, saat {1}.", who, time)));
        }
        return reminders.stream().filter(r -> CareRules.instant(r.at()).isAfter(now)).toList();
    }

    // Saklama

    private void change(UUID uuid, UnaryOperator<Stored> work) {
        shared.change(SHARED, previous -> {
            var old = require(uuid);
            var next = work.apply(old);
            if (next != old) save(next);
            return null;
        });
    }

    private List<Stored> all() {
        return db.sql("SELECT id, payload FROM sealed_appointment").query((r, n) -> open(r.getString("id"), r.getBytes("payload"))).list();
    }

    private Optional<Stored> find(String id) {
        return db.sql("SELECT id, payload FROM sealed_appointment WHERE id = :id").param("id", id).query((r, n) -> open(id, r.getBytes("payload"))).optional();
    }

    private Stored require(UUID uuid) {
        return find(uuid.toString()).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, tr("Randevu yok")));
    }

    private void save(Stored a) {
        db.sql("INSERT INTO sealed_appointment (id, payload) VALUES (:id, :payload) ON CONFLICT (id) DO UPDATE SET payload = excluded.payload")
                .param("id", a.id()).param("payload", seal.close("appointment/" + a.id(), json.writeValueAsBytes(a))).update();
    }

    private Stored open(String id, byte[] sealed) {
        return json.readValue(seal.open("appointment/" + id, sealed), Stored.class);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }

    private void requireEnabled() {
        if (!professionals.enabled()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, tr("Bu sunucuda uzman görüşmesi kapalı"));
    }

    private static void checkVersion(String version) {
        if (!TEXTS.equals(version)) throw conflict(tr("Metin değişti; sayfayı yenileyip yeniden okuyun"));
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
