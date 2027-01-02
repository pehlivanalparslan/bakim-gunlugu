package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.bakimgunlugu.GlucoseAlert.Kind;
import org.bakimgunlugu.GlucoseAlert.Profiles;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Şeker uyarısını ve "ilgileniyorum" haberini iPhone'a Apple'ın bildirim hizmetiyle yollar; telefonun uyanmasını beklemez.
 * Apple anahtarı ücretli üyelikle alınır, ayarlanmadıysa bütünüyle kapalıdır. Telefonun kendi uyarısı yine çalışır.
 */
@Component
class PhoneAlerts {
    /** news: diğer kişilerin haberleri. feed: aile akışı; eski uygulama göndermez. profiles null ise şeker uyarısı istenmemiştir. */
    record Input(String token, String zone, boolean news, Boolean feed, Profiles profiles) {}

    /** quietUntil: her türün yeniden gelebileceği an. */
    private record Phone(String person, String token, String language, String zone, boolean news, Boolean feed, Profiles profiles, Map<Kind, Long> quietUntil) {
        Phone raised(Kind kind, Instant now) {
            return new Phone(person, token, language, zone, news, feed, profiles, GlucoseAlert.raised(quietUntil, kind, now));
        }
    }

    private static final Logger LOG = LoggerFactory.getLogger(PhoneAlerts.class);
    private static final int MAX_PHONES = 50;

    private final JdbcClient db;
    private final Seal seal;
    private final JsonMapper json;
    private final ApplePush apple;
    private final Members members;
    private final CurrentDiary current;
    private final Diaries diaries;
    private final Clock clock;

    PhoneAlerts(JdbcClient db, Seal seal, JsonMapper json, ApplePush apple, Members members, CurrentDiary current, Diaries diaries, Clock clock) {
        this.db = db;
        this.seal = seal;
        this.json = json;
        this.apple = apple;
        this.members = members;
        this.current = current;
        this.diaries = diaries;
        this.clock = clock;
    }

    /** Hiçbiri istenmiyorsa telefon silinir. Susma süreleri ayar değişince korunur. */
    void save(Person person, Input input) {
        if (input.token() == null || !input.token().matches("[0-9a-f]{32,400}")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, tr("Telefon anahtarı geçersiz"));
        var id = id(input.token());
        if (!input.news() && !Boolean.TRUE.equals(input.feed()) && input.profiles() == null) {
            db.sql("DELETE FROM sealed_phone WHERE id = :id").param("id", id).update();
            return;
        }
        if (!apple.ready()) throw new ResponseStatusException(HttpStatus.CONFLICT, tr("Sunucuda Apple bildirim anahtarı ayarlı değil"));
        if (!knownZone(input.zone()) || input.profiles() != null && !input.profiles().valid()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, tr("Uyarı ayarı geçersiz"));
        var phones = phones();
        var old = phones.stream().filter(p -> p.token().equals(input.token())).findFirst();
        if (old.isEmpty() && phones.size() >= MAX_PHONES) throw new ResponseStatusException(HttpStatus.CONFLICT, tr("En çok {0} telefon eklenebilir", MAX_PHONES));
        // Aynı telefona başkası girdiyse öncekinin susma süresi taşınmaz.
        var quiet = old.filter(p -> p.person().equals(person.id())).map(Phone::quietUntil).orElse(Map.of());
        write(new Phone(person.id(), input.token(), Texts.language(), input.zone(), input.news(), input.feed(), input.profiles(), quiet));
    }

    /** Kaynaktan yeni okunan ölçümler; eskiden yeniyedir. */
    void glucose(List<LiveReading> readings) {
        if (!apple.ready() || readings.isEmpty()) return;
        var now = clock.instant();
        for (var phone : phones()) {
            if (phone.profiles() == null || !allowed(phone)) continue;
            var zone = ZoneId.of(phone.zone());
            Texts.use(phone.language());
            GlucoseAlert.of(readings, phone.profiles().at(now, zone), zone, now)
                    .filter(a -> GlucoseAlert.allows(phone.quietUntil(), a.kind(), now))
                    // Gönderilemeyen uyarı gelmiş sayılmaz; sonraki ölçümde yeniden denenir.
                    .filter(a -> send(phone, alert(a.kind().group, a.title(), a.text(), a.kind().isLow() ? ApplePush.Level.URGENT : ApplePush.Level.USUAL,
                            a.kind() == Kind.veryLow, a.kind().isLow() && phone.news())))
                    .ifPresent(a -> update(phone.raised(a.kind(), now)));
        }
        Texts.clear();
    }

    /** Haberi veren kişinin kendi telefonlarına gitmez. İstek beklemesin diye ayrı iş parçacığında gönderilir. */
    void news(Person sender, Attention.Kind kind) {
        if (!apple.ready()) return;
        var clockNow = clock.instant();
        var diary = current.id();
        Thread.ofVirtual().name("haber").start(() -> current.run(diary, () -> {
            for (var phone : phones()) {
                if (!phone.news() || phone.person().equals(sender.id()) || !allowed(phone)) continue;
                Texts.use(phone.language());
                var at = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.of(phone.zone())).format(clockNow);
                var help = kind == Attention.Kind.HELP;
                send(phone, alert("haber", help ? tr("{0} bakmanızı istiyor", sender.name()) : tr("{0} ilgileniyor", sender.name()),
                        help ? tr("Saat {0}. Bakabilecekseniz \"Ben ilgileniyorum\" deyin.", at) : tr("Saat {0}. Şeker verildiği anlamına gelmez; şekeri izlemeyi sürdürün.", at),
                        help ? ApplePush.Level.URGENT : ApplePush.Level.USUAL, false, help));
            }
        }));
    }

    /** Aile akışının sessiz bildirimi; şeker uyarısından ayrı addadır ve onun yerine geçmez. sees: kişinin izni ve seçimi. */
    void feed(Person sender, Predicate<Person> sees, Supplier<String> title) {
        if (!apple.ready()) return;
        var diary = current.id();
        Thread.ofVirtual().name("akis").start(() -> current.run(diary, () -> {
            for (var phone : phones()) {
                if (!Boolean.TRUE.equals(phone.feed()) || phone.person().equals(sender.id()) || members.active(phone.person()).filter(sees).isEmpty()) continue;
                Texts.use(phone.language());
                send(phone, alert("akis", title.get(), tr("Görmek için uygulamayı açın."), ApplePush.Level.USUAL, false, false));
            }
        }));
    }

    /** Telefon iki çocuğun günlüğüne bağlı olabilir: başlıkta kimin olduğu yazar ve birinin uyarısı ötekininkinin yerine geçmez. */
    private ApplePush.Alert alert(String id, String title, String text, ApplePush.Level level, boolean critical, boolean answer) {
        if (!current.many()) return new ApplePush.Alert(null, id, title, text, level, critical, answer);
        var name = diaries.name(current.id());
        return new ApplePush.Alert(current.id(), id + "-" + current.id(), name.isEmpty() ? title : name + ": " + title, text, level, critical, answer);
    }

    /** Erişimi biten veya şekeri artık görmeyen kişiye değer yollanmaz. */
    private boolean allowed(Phone phone) {
        return members.active(phone.person()).filter(p -> p.may(Permission.GLUCOSE)).isPresent();
    }

    private boolean send(Phone phone, ApplePush.Alert alert) {
        try {
            apple.alert(phone.token(), alert);
            return true;
        } catch (ApplePush.Rejected e) {
            LOG.warn("Telefona uyarı gönderilemedi: {}", e.getMessage());
            // Uygulama silinmiş; yeniden kurulunca yeni anahtar gelir.
            if (e.status == 410) db.sql("DELETE FROM sealed_phone WHERE id = :id").param("id", id(phone.token())).update();
        } catch (IOException e) {
            LOG.warn("Telefona uyarı gönderilemedi: {}", e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return false;
    }

    private List<Phone> phones() {
        return db.sql("SELECT id, payload FROM sealed_phone").query((row, n) -> json.readValue(seal.open(row.getString("id"), row.getBytes("payload")), Phone.class)).list();
    }

    private void write(Phone phone) {
        db.sql("INSERT INTO sealed_phone (id, payload) VALUES (:id, :payload) ON CONFLICT (id) DO UPDATE SET payload = excluded.payload")
                .param("id", id(phone.token())).param("payload", sealed(phone)).update();
    }

    /** Bu sırada telefon silindiyse geri gelmez. */
    private void update(Phone phone) {
        db.sql("UPDATE sealed_phone SET payload = :payload WHERE id = :id").param("id", id(phone.token())).param("payload", sealed(phone)).update();
    }

    private byte[] sealed(Phone phone) {
        return seal.close(id(phone.token()), json.writeValueAsBytes(phone));
    }

    private static boolean knownZone(String zone) {
        try {
            return zone != null && ZoneId.of(zone) != null;
        } catch (DateTimeException e) {
            return false;
        }
    }

    private static String id(String token) {
        try {
            return "phone-" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
