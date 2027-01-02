package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Birden çok günlüklü sunucuya giren kişiler. Kişi bir kez hesap açar ve kendi günlüğünün sahibi, başka günlüklerin üyesi olabilir.
 * İzinleri burada değil, katıldığı her günlüğün kendisindedir (Members). sign-up.open kapalıyken hesap yalnız davetle açılır.
 */
@Component
class People {
    private static final String LOGIN = "kisi:";
    /** Özet biçiminde olmadığı için hiçbir ad veya şifre bunlarla eşleşmez. */
    private static final String NO_LOGIN = "-";
    private static final String NO_PASSWORD = "";
    private static final int CODE = 16;
    private static final int RECOVERY_CODE = 20;
    private static final int MAX_NAME = 40;
    private static final int MAX_INVITES = 100;
    private static final int FREE_FAILURES = 5;
    private static final Duration WAIT = Duration.ofSeconds(30);
    private static final Duration FAMILY_INVITE = Duration.ofDays(7);

    /** login: kullanıcı adı; Google, Apple veya e-postayla açılan hesapta yoktur. notice: hesap açarken okuduğu aydınlatma metninin sürümü.
     *  mayCreate: günlük açabilir. operator: yeni aile davet edebilir. */
    private record Stored(String login, String name, String createdAt, String notice, boolean mayCreate, boolean operator) {}

    /** Oturumdaki kişi. Kullanıcı adı yoksa login boştur. */
    record Account(String id, String login, String name, boolean mayCreate, boolean operator) {}

    record SignUp(String code, String login, String name, String password, String notice) {}

    /** deviceKey: telefonun şifre yerine saklayacağı anahtar; istenmediyse yoktur. */
    record Entry(String session, String deviceKey) {}

    /** Kurtarma kodu yalnız bir kez gösterilir. */
    record Created(String session, String recoveryCode) {}

    /** owner: kodu kullanan kişi günlüğün sahibi olur (DiaryMove). */
    private record Note(String text, String by, Boolean owner) {}

    record FamilyInvite(String id, String note, String validUntil) {}

    record InviteCode(String code, String validUntil) {}

    /** diary: davet edilen günlük; yeni aile davetinde boştur. owner: günlük, kodu kullananın olur. */
    record Invite(String diary, String validUntil, boolean owner) {}

    private record Row(String id, String hash, String recovery, int epoch, Stored stored) {}

    private final Diaries diaries;
    private final SignInGuard guard;
    private final org.bakimgunlugu.Account setup;
    private final Consent consent;
    private final Identities identities;
    private final boolean open;
    private final JsonMapper json;
    private final Clock clock;
    private final JdbcClient db;
    private final TransactionTemplate transaction;
    /** Bilinmeyen adda da aynı süre harcansın. */
    private final String unknownHash;

    People(DataSource main, Diaries diaries, SignInGuard guard, org.bakimgunlugu.Account setup, Consent consent, Identities identities, CurrentDiary current, JsonMapper json, Clock clock,
            @Value("${sign-up.open}") boolean open) {
        this.diaries = diaries;
        this.guard = guard;
        this.setup = setup;
        this.consent = consent;
        this.identities = identities;
        this.open = open;
        this.json = json;
        this.clock = clock;
        db = JdbcClient.create(main);
        transaction = new TransactionTemplate(new JdbcTransactionManager(main));
        unknownHash = current.many() ? guard.hash(SignInGuard.newCode(CODE)) : "";
    }

    // Hesap ve giriş

    /** Yeni aile davetiyle veya bir günlüğün davetiyle hesap açar. İlk hesap kurulum koduyla açılır ve yeni aileleri o davet eder. */
    Created signUp(SignUp input) {
        var login = checkedLogin(input.login());
        SignInGuard.checkNew(input.password());
        var recovery = SignInGuard.newCode(RECOVERY_CODE);
        var id = create(input.code(), login, input.name(), input.password(), recovery, input.notice(), false, person -> {});
        return new Created(session(id, 0), grouped(recovery));
    }

    /** Kimliği doğrulanmış kişiye hesap açar. Kurtarma kodu verilmez: kişi hesabına aynı yoldan döner. spend: bileti tüketir. */
    String signUp(SignInController.SignUp input, Proofs.Proven proven, Runnable spend) {
        var email = proven.provider().equals(Identities.EMAIL);
        if (email) SignInGuard.checkNew(input.password());
        return create(input.code(), null, input.name(), email ? input.password() : null, SignInGuard.newCode(RECOVERY_CODE), input.notice(), open, person -> {
            if (!identities.add(person, proven)) throw problem(HttpStatus.CONFLICT, tr("Bu girişle zaten bir hesap var"));
            spend.run();
        });
    }

    /** Hesabı olmayan birine kod gönderilir mi. */
    boolean maySignUp(String code) {
        if (!anyone()) return setup.isSetupCode(code);
        return open || invite(code).isPresent();
    }

    boolean openToAll() {
        return open;
    }

    /** uninvited: davet kodu boşsa da hesap açılır. more: aynı veritabanı işleminde yapılır, hata verirse hesap da açılmaz. */
    private String create(String code, String login, String givenName, String password, String recovery, String notice, boolean uninvited, Consumer<String> more) {
        var name = checkedName(givenName);
        if (!consent.isCurrentNotice(notice)) throw problem(HttpStatus.CONFLICT, tr("Aydınlatma metni değişti; sayfayı yenileyip yeniden okuyun"));
        var anyone = anyone();
        var first = !anyone && setup.isSetupCode(code);
        // İlk hesap sunucuyu yönetir; kurulum kodu olmadan açılamaz.
        var free = uninvited && anyone && plain(code).isEmpty();
        var invite = first || free ? null : invite(code).orElseThrow(People::wrongCode);
        var family = invite == null || invite.diary() == null;
        // Taşınan günlüğün sahibi, davetle katılanlardan farklı olarak başka günlük de kurabilir.
        var mayCreate = family || invite.owner();
        var id = UUID.randomUUID().toString();
        // Yavaş olan özet, veritabanı işlemi açılmadan alınır.
        var hash = password == null ? NO_PASSWORD : guard.hash(password);
        transaction.executeWithoutResult(status -> {
            // Aile daveti burada, günlük daveti katılınca (accept) tükenir.
            if (invite != null && family && db.sql("DELETE FROM server_invite WHERE code = :code").param("code", codeId(code)).update() == 0) throw wrongCode();
            var stored = new Stored(login, name, CareRules.iso(clock.instant()), notice, mayCreate, first);
            var added = db.sql("INSERT INTO server_person (id, login, password_hash, recovery, epoch, failures, blocked_until, payload) VALUES (:id, :login, :hash, :recovery, 0, 0, 0, :payload) "
                    + "ON CONFLICT (login) DO NOTHING").param("id", id).param("login", login == null ? NO_LOGIN + id : loginId(login)).param("hash", hash).param("recovery", recoveryId(id, recovery))
                    .param("payload", close(id, stored)).update();
            // Hata daveti de geri verir; kişi başka bir adla yeniden dener.
            if (added == 0) throw problem(HttpStatus.CONFLICT, tr("Bu kullanıcı adı alınmış; başka bir ad seçin"));
            more.accept(id);
        });
        return id;
    }

    /** login: kullanıcı adı veya doğrulanmış e-posta. Telefon, şifre yerine kendi anahtarını da gönderebilir. */
    String signIn(String login, String password) {
        if (Identities.isDeviceKey(password)) return byDevice(password);
        var found = candidates(login);
        if (found.isEmpty()) guard.matches(password, unknownHash);
        for (var row : found) {
            charge(Optional.of(row));
            if (!matches(password, row)) continue;
            settle(row);
            return session(row.id(), row.epoch());
        }
        throw problem(HttpStatus.FORBIDDEN, tr("Kullanıcı adı veya şifre yanlış"));
    }

    /** Başkasının adresini kullanıcı adı yapan kişi, adresin sahibinin girişini engelleyemez: ikisine de bakılır. */
    private List<Row> candidates(String login) {
        var byEmail = login == null ? Optional.<Row>empty() : identities.byEmail(login).flatMap(this::byId);
        return Stream.concat(byEmail.stream(), byLogin(login).stream()).distinct().toList();
    }

    private boolean matches(String password, Row row) {
        // Şifresi olmayan hesapta da aynı süre harcanır.
        var none = row.hash().equals(NO_PASSWORD);
        return guard.matches(password, none ? unknownHash : row.hash()) && !none;
    }

    private String byDevice(String key) {
        return identities.useDevice(key).flatMap(d -> byId(d.person()).filter(r -> r.epoch() == d.epoch()).map(r -> session(r.id(), r.epoch()) + ":" + d.id()))
                .orElseThrow(() -> problem(HttpStatus.FORBIDDEN, tr("Bu telefonun girişi sona erdi. Yeniden giriş yapın")));
    }

    /** Kimliği doğrulanmış kişinin oturumu. */
    Entry enter(String id, boolean device) {
        var row = byId(id).orElseThrow();
        if (!device) return new Entry(session(id, row.epoch()), null);
        var key = identities.newDevice(id, row.epoch());
        return new Entry(session(id, row.epoch()) + ":" + identities.deviceId(key), key);
    }

    /** Çıkış yapan telefonun anahtarı da geçersiz olur. */
    void signedOut(String session) {
        var parts = session.split(":");
        if (session.startsWith(LOGIN) && parts.length > 3) identities.forgetDevice(parts[3]);
    }

    String signOutOthers(Account person) {
        db.sql("UPDATE server_person SET epoch = epoch + 1 WHERE id = :id").param("id", person.id()).update();
        identities.forgetDevices(person.id());
        return session(person.id(), byId(person.id()).orElseThrow().epoch());
    }

    boolean hasPassword(Account person) {
        return byId(person.id()).filter(r -> !r.hash().equals(NO_PASSWORD)).isPresent();
    }

    void addWay(Account person, Proofs.Proven proven, Runnable spend) {
        transaction.executeWithoutResult(status -> {
            if (!identities.add(person.id(), proven)) {
                throw problem(HttpStatus.CONFLICT, identities.person(proven.provider(), proven.subject()).isPresent() ? tr("Bu giriş zaten bir hesaba bağlı")
                        : tr("Hesabınızda bu türden bir giriş var. Önce onu kaldırın"));
            }
            spend.run();
        });
    }

    /** Hesaba girilecek en az bir yol kalmalıdır. */
    void removeWay(Account person, String provider) {
        transaction.executeWithoutResult(status -> {
            // Aynı anda iki yol birden kaldırılamasın diye kişinin satırı kilitlenir.
            db.sql("UPDATE server_person SET failures = failures WHERE id = :id").param("id", person.id()).update();
            var left = identities.of(person.id()).stream().map(Identities.Way::provider).filter(p -> !p.equals(provider)).toList();
            var password = hasPassword(person) && (!person.login().isEmpty() || left.contains(Identities.EMAIL));
            if (!password && left.stream().noneMatch(Identities.PROVIDERS::contains)) throw problem(HttpStatus.CONFLICT, tr("Bu, hesabınıza girebildiğiniz tek yol. Önce başka bir yol ekleyin"));
            identities.remove(person.id(), provider);
        });
    }

    /** E-postasını doğrulayan kişinin yeni şifresi. */
    Created reset(String id, String password) {
        return renew(byId(id).orElseThrow(), password);
    }

    /** Google veya Apple ile açılan hesaba ilk şifre. */
    Created firstPassword(Account person, String password) {
        SignInGuard.checkNew(password);
        var row = byId(person.id()).orElseThrow();
        if (!row.hash().equals(NO_PASSWORD)) throw problem(HttpStatus.FORBIDDEN, tr("Şifre yanlış"));
        if (person.login().isEmpty() && identities.of(person.id()).stream().noneMatch(w -> w.provider().equals(Identities.EMAIL))) {
            throw problem(HttpStatus.CONFLICT, tr("Şifreyle girebilmek için önce e-postanızı ekleyin"));
        }
        return renew(row, password);
    }

    /** Şifresini unutan kişi yenisini belirler; eski oturumları kapanır ve yeni bir kurtarma kodu alır. */
    Created recover(String login, String code, String password) {
        SignInGuard.checkNew(password);
        var row = candidates(login).stream().findFirst();
        charge(row);
        if (row.isEmpty() || !row.get().recovery().equals(recoveryId(row.get().id(), code))) throw problem(HttpStatus.FORBIDDEN, tr("Kullanıcı adı veya kurtarma kodu yanlış"));
        return renew(row.get(), password);
    }

    Created changePassword(Account person, String old, String password) {
        SignInGuard.checkNew(password);
        var row = byId(person.id()).orElseThrow();
        charge(Optional.of(row));
        if (!matches(old, row)) throw problem(HttpStatus.FORBIDDEN, tr("Şifre yanlış"));
        return renew(row, password);
    }

    /** Geri alınamayan işten önce şifre yeniden sorulur: açık bırakılmış bir telefon günlüğü silemesin. */
    void confirm(Account person, String password) {
        var row = byId(person.id()).orElseThrow();
        charge(Optional.of(row));
        if (!matches(password, row)) throw problem(HttpStatus.FORBIDDEN, tr("Şifre yanlış"));
        settle(row);
    }

    /** Sunucuyu yöneten kişi giderse kimse yeni aile davet edemez. */
    void requireDeletable(Account person) {
        if (person.operator()) throw problem(HttpStatus.CONFLICT, tr("Sunucuyu yöneten hesap silinemez"));
    }

    /** Günlükleri çağıran siler. */
    void delete(Account person) {
        requireDeletable(person);
        transaction.executeWithoutResult(status -> {
            db.sql("DELETE FROM server_membership WHERE person = :person").param("person", person.id()).update();
            db.sql("DELETE FROM server_plan WHERE person = :person").param("person", person.id()).update();
            db.sql("DELETE FROM server_usage WHERE person = :person").param("person", person.id()).update();
            identities.removeAll(person.id());
            db.sql("DELETE FROM server_person WHERE id = :person").param("person", person.id()).update();
        });
    }

    boolean isOperator(String id) {
        return byId(id).map(r -> r.stored().operator()).orElse(false);
    }

    Optional<String> idOf(String login) {
        return candidates(login).stream().map(Row::id).findFirst();
    }

    void leave(Account person, String diary) {
        db.sql("DELETE FROM server_membership WHERE person = :person AND diary = :diary").param("person", person.id()).param("diary", diary).update();
    }

    boolean anyone() {
        return db.sql("SELECT COUNT(*) FROM server_person").query(Integer.class).single() > 0;
    }

    private Created renew(Row row, String password) {
        var recovery = SignInGuard.newCode(RECOVERY_CODE);
        var changed = db.sql("UPDATE server_person SET password_hash = :hash, recovery = :recovery, epoch = epoch + 1, failures = 0, blocked_until = 0 WHERE id = :id AND epoch = :epoch")
                .param("hash", guard.hash(password)).param("recovery", recoveryId(row.id(), recovery)).param("id", row.id()).param("epoch", row.epoch()).update();
        if (changed == 0) throw problem(HttpStatus.CONFLICT, tr("Şifre az önce değişti; yeniden giriş yapın"));
        identities.forgetDevices(row.id());
        return new Created(session(row.id(), row.epoch() + 1), grouped(recovery));
    }

    /** Hak, şifreye bakılmadan önce düşülür; aynı anda gelen denemeler ek hak kazandırmaz. */
    private void charge(Optional<Row> row) {
        if (row.isEmpty()) return;
        var now = clock.instant();
        var allowed = db.sql("UPDATE server_person SET failures = failures + 1, blocked_until = CASE WHEN failures + 1 >= " + FREE_FAILURES + " THEN CAST(:until AS BIGINT) ELSE 0 END "
                + "WHERE id = :id AND blocked_until <= :now").param("until", now.plus(WAIT).toEpochMilli()).param("id", row.get().id()).param("now", now.toEpochMilli()).update();
        if (allowed == 0) throw problem(HttpStatus.TOO_MANY_REQUESTS, tr("Çok fazla yanlış deneme. 30 saniye sonra yeniden deneyin"));
    }

    private void settle(Row row) {
        db.sql("UPDATE server_person SET failures = 0, blocked_until = 0 WHERE id = :id").param("id", row.id()).update();
    }

    Optional<Account> signedIn(String session) {
        if (!session.startsWith(LOGIN)) return Optional.empty();
        var parts = session.split(":");
        return byId(parts[1]).filter(r -> String.valueOf(r.epoch()).equals(parts[2]))
                .map(r -> new Account(r.id(), r.stored().login() == null ? "" : r.stored().login(), r.stored().name(), r.stored().mayCreate(), r.stored().operator()));
    }

    // Günlükler ve üyelik

    /** Kişinin katıldığı günlükler ve her birindeki kimliği. */
    record Membership(String diary, String member) {}

    List<Membership> memberships(Account person) {
        return db.sql("SELECT m.diary, m.member FROM server_membership m JOIN server_diary d ON d.id = m.diary WHERE m.person = :person ORDER BY d.created, d.id")
                .param("person", person.id()).query((row, n) -> new Membership(row.getString("diary"), row.getString("member"))).list();
    }

    void join(Account person, String diary, String member) {
        transaction.executeWithoutResult(status -> {
            // Üyelik el değiştirdiyse eski kişi, kişi yeniden davet edildiyse eski kaydı gider.
            db.sql("DELETE FROM server_membership WHERE diary = :diary AND (person = :person OR member = :member)")
                    .param("diary", diary).param("person", person.id()).param("member", member).update();
            db.sql("INSERT INTO server_membership (person, diary, member) VALUES (:person, :diary, :member)")
                    .param("person", person.id()).param("diary", diary).param("member", member).update();
        });
    }

    // Davetler

    /** Yeni bir ailenin hesap açıp kendi günlüğünü kurması için. Davet eden kişi o günlüğü göremez. */
    InviteCode inviteFamily(Account operator, String note) {
        requireOperator(operator);
        if (note != null && note.strip().length() > MAX_NAME) throw problem(HttpStatus.BAD_REQUEST, tr("Not en çok 40 karakter olabilir"));
        if (familyInvites(operator).size() >= MAX_INVITES) throw problem(HttpStatus.CONFLICT, tr("Kullanılmamış çok fazla davet var; birini iptal edin"));
        var code = SignInGuard.newCode(CODE);
        var until = clock.instant().plus(FAMILY_INVITE);
        addInvite(code, null, until, new Note(note == null ? "" : note.strip(), operator.id(), null));
        return new InviteCode(grouped(code), CareRules.iso(until));
    }

    List<FamilyInvite> familyInvites(Account operator) {
        requireOperator(operator);
        return db.sql("SELECT code, expires, payload FROM server_invite WHERE diary IS NULL AND expires > :now ORDER BY expires").param("now", clock.millis())
                .query((row, n) -> new FamilyInvite(row.getString("code"), note(row.getString("code"), row.getBytes("payload")).text(), CareRules.iso(Instant.ofEpochMilli(row.getLong("expires"))))).list();
    }

    void cancelFamilyInvite(Account operator, String id) {
        requireOperator(operator);
        db.sql("DELETE FROM server_invite WHERE code = :code AND diary IS NULL").param("code", id).update();
    }

    /** Günlüğün kendi daveti (Members) hangi günlüğe ait olduğu bulunabilsin diye buraya da yazılır. */
    void rememberInvite(String diary, Members.Invite invite) {
        addInvite(invite.code(), diary, CareRules.instant(invite.validUntil()), new Note("", "", null));
    }

    private void addInvite(String code, String diary, Instant until, Note note) {
        db.sql("DELETE FROM server_invite WHERE expires <= :now").param("now", clock.millis()).update();
        addInvite(db, diaries.seal(), json, code, diary, until, note);
    }

    private static void addInvite(JdbcClient db, Seal seal, JsonMapper json, String code, String diary, Instant until, Note note) {
        var id = codeId(seal, code);
        db.sql("INSERT INTO server_invite (code, diary, expires, payload) VALUES (:code, :diary, :expires, :payload)").param("code", id)
                .param("diary", diary, Types.VARCHAR).param("expires", until.toEpochMilli()).param("payload", seal.close("invite/" + id, json.writeValueAsBytes(note))).update();
    }

    /** Sunucuya taşınan günlüğün sahibi için tek kullanımlık kod; öncekiler geçersiz olur. */
    static String inviteOwner(JdbcClient db, Seal seal, String diary, Instant now) {
        var code = SignInGuard.newCode(CODE);
        db.sql("DELETE FROM server_invite WHERE diary = :diary").param("diary", diary).update();
        addInvite(db, seal, JsonMapper.builder().build(), code, diary, now.plus(FAMILY_INVITE), new Note("", "", true));
        return grouped(code);
    }

    /** Kod 80 bittir, denenerek bulunamaz; yanlış denemeler sayılmaz. */
    Optional<Invite> invite(String code) {
        return db.sql("SELECT diary, expires, payload FROM server_invite WHERE code = :code AND expires > :now").param("code", codeId(code)).param("now", clock.millis())
                .query((row, n) -> new Invite(row.getString("diary"), CareRules.iso(Instant.ofEpochMilli(row.getLong("expires"))),
                        Boolean.TRUE.equals(note(codeId(code), row.getBytes("payload")).owner()))).optional();
    }

    void used(String code) {
        take(code);
    }

    /** İki kişi aynı anda kullanırsa yalnız biri true alır. */
    boolean take(String code) {
        return db.sql("DELETE FROM server_invite WHERE code = :code").param("code", codeId(code)).update() == 1;
    }

    static ResponseStatusException wrongCode() {
        return problem(HttpStatus.FORBIDDEN, tr("Davet kodu yanlış, kullanılmış veya süresi dolmuş"));
    }

    private static void requireOperator(Account person) {
        if (!person.operator()) throw problem(HttpStatus.FORBIDDEN, tr("Yeni aileyi yalnız sunucuyu yöneten kişi davet edebilir"));
    }

    // Saklama

    private Optional<Row> byLogin(String login) {
        return login == null || login.isBlank() ? Optional.empty() : find("login", loginId(login));
    }

    private Optional<Row> byId(String id) {
        return find("id", id);
    }

    private Optional<Row> find(String column, String value) {
        return db.sql("SELECT id, password_hash, recovery, epoch, payload FROM server_person WHERE " + column + " = :value").param("value", value)
                .query((r, n) -> new Row(r.getString("id"), r.getString("password_hash"), r.getString("recovery"), r.getInt("epoch"),
                        json.readValue(diaries.seal().open("person/" + r.getString("id"), r.getBytes("payload")), Stored.class))).optional();
    }

    private byte[] close(String id, Stored stored) {
        return diaries.seal().close("person/" + id, json.writeValueAsBytes(stored));
    }

    private Note note(String code, byte[] payload) {
        return json.readValue(diaries.seal().open("invite/" + code, payload), Note.class);
    }

    private static String session(String id, int epoch) {
        return LOGIN + id + ":" + epoch;
    }

    private String loginId(String login) {
        return diaries.seal().id("login/" + normalLogin(login));
    }

    private String codeId(String code) {
        return codeId(diaries.seal(), code);
    }

    private static String codeId(Seal seal, String code) {
        return seal.id("invite/" + plain(code));
    }

    private String recoveryId(String person, String code) {
        return diaries.seal().id("recovery/" + person + "/" + plain(code));
    }

    private static String plain(String code) {
        return code == null ? "" : code.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
    }

    private static String grouped(String code) {
        return code.replaceAll("(.{4})(?!$)", "$1-");
    }

    static String checkedName(String name) {
        if (name == null || name.isBlank() || name.strip().length() > MAX_NAME) throw problem(HttpStatus.BAD_REQUEST, tr("Ad 1 ile 40 karakter arasında olmalı"));
        return name.strip();
    }

    /** Türkçe klavyede yazılan "I" ile "ı", "İ" ile "i" aynı ada gider. */
    private static String normalLogin(String login) {
        return login.strip().toLowerCase(Locale.of("tr")).replace('ı', 'i');
    }

    private static String checkedLogin(String login) {
        if (login == null || !normalLogin(login).matches("[a-z0-9._@+-]{3,60}")) {
            throw problem(HttpStatus.BAD_REQUEST, tr("Kullanıcı adı 3 ile 60 karakter arasında olmalı; harf, rakam, nokta, tire ve @ kullanılabilir"));
        }
        return login.strip();
    }

    private static ResponseStatusException problem(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }
}
