package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;
import static org.bakimgunlugu.Texts.trKey;
import static org.bakimgunlugu.Texts.trOf;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.bakimgunlugu.SignInGuard.Counter;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Günlüğün paylaşıldığı kişiler: rol, izinler, bitiş tarihi, davet ve iptal. Şifreyi kişi davet koduyla kendisi belirler;
 * günlük sahibi bilmez. Bitiş tarihi zorunludur: süre dolunca erişim kesilir ve izinler yeniden değerlendirilir.
 */
@Component
class Members {
    private static final String SHARED = "members";
    private static final String OWNER_LOGIN = "sahip";
    private static final String MEMBER_LOGIN = "uye:";
    private static final String DEFAULT_OWNER_NAME = trKey("Günlük sahibi");
    private static final int CODE = 16;
    private static final int MAX_NAME = 40;
    private static final int MAX_MEMBERS = 50;
    private static final Duration INVITE = Duration.ofDays(3);
    private static final Duration ENDING = Duration.ofDays(14);

    /** epoch: yeni davet eski şifreyi ve eski oturumları geçersiz kılar. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record Member(String id, String name, Role role, List<Permission> permissions, String until, String invitedUntil, String joinedAt, String withdrawnAt, int epoch) {
        Member invited(Instant validUntil) {
            return new Member(id, name, role, permissions, until, CareRules.iso(validUntil), null, null, epoch + 1);
        }

        Member joined(Instant now) {
            return new Member(id, name, role, permissions, until, null, CareRules.iso(now), null, epoch);
        }

        Member withdrawn(Instant now) {
            return new Member(id, name, role, permissions, until, null, joinedAt, CareRules.iso(now), epoch + 1);
        }

        boolean open(Instant now) {
            return withdrawnAt == null && now.isBefore(CareRules.instant(until));
        }

        Person person() {
            return new Person(id, name, role, permissions.isEmpty() ? Set.of() : EnumSet.copyOf(permissions), until);
        }
    }

    record Input(String name, Role role, List<Permission> permissions, OffsetDateTime until) {}

    /** status: new (davet edilmedi), invited, active, ending (14 günden az kaldı), ended veya withdrawn. editable: isteği yapan değiştirebilir. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record View(String id, String name, Role role, String roleName, List<Permission> permissions, String until, String status, String invitedUntil, boolean editable) {}

    record Invite(String code, String validUntil) {}

    private final JdbcClient db;
    private final Seal seal;
    private final JsonMapper json;
    private final SharedState shared;
    private final SignInGuard guard;
    private final Settings settings;
    private final AccessLog log;
    private final Plans plans;
    private final Clock clock;
    /** Bilinmeyen adda da aynı süre harcansın ki yanıt süresi kimin kayıtlı olduğunu söylemesin. */
    private final String unknownHash;

    Members(JdbcClient db, Seal seal, JsonMapper json, SharedState shared, SignInGuard guard, Settings settings, AccessLog log, Plans plans, Clock clock) {
        this.db = db;
        this.seal = seal;
        this.json = json;
        this.shared = shared;
        this.guard = guard;
        this.settings = settings;
        this.log = log;
        this.plans = plans;
        this.clock = clock;
        unknownHash = guard.hash(SignInGuard.newCode(CODE));
    }

    // Oturum

    static String ownerLogin() {
        return OWNER_LOGIN;
    }

    Person owner() {
        return Person.owner(settings.ownerName().orElseGet(() -> trOf(DEFAULT_OWNER_NAME)));
    }

    /** Oturumdaki kimlik hâlâ geçerliyse kişi; erişim bittiyse boş. */
    Optional<Person> signedIn(String login) {
        if (OWNER_LOGIN.equals(login)) return Optional.of(owner());
        if (!login.startsWith(MEMBER_LOGIN)) return Optional.empty();
        var parts = login.split(":");
        return find(parts[1]).filter(m -> m.joinedAt() != null && String.valueOf(m.epoch()).equals(parts[2]) && m.open(clock.instant())).map(Member::person);
    }

    boolean isOwnerName(String name) {
        return name == null || name.isBlank() || normal(name).equals(normal(owner().name()));
    }

    /** Hata iletisi adın kayıtlı olup olmadığını söylemez. */
    String verify(String name, String password) {
        var now = clock.instant();
        var login = new String[1];
        guard.check(Counter.MEMBERS, () -> {
            var row = db.sql("SELECT id, password_hash, payload FROM sealed_member WHERE login = :login").param("login", login(name))
                    .query((r, n) -> new Object[] {open(r.getString("id"), r.getBytes("payload")), r.getString("password_hash")}).optional();
            var hash = row.map(r -> (String) r[1]).orElse(null);
            var right = guard.matches(password, hash == null ? unknownHash : hash) && hash != null;
            if (!right || !((Member) row.get()[0]).open(now)) return false;
            login[0] = principal((Member) row.get()[0]);
            return true;
        }, tr("Ad veya şifre yanlış ya da erişiminiz sona erdi"));
        return login[0];
    }

    /** Davet kodu bir kez kullanılır. */
    String join(String code, String password) {
        SignInGuard.checkNew(password);
        return principal(take(code, guard.hash(password)));
    }

    /** Hesabı sunucuda olan kişi (People) davetle katılır; günlükte şifresi olmaz. Üyenin kimliğini döndürür. */
    String accept(String code) {
        return take(code, null).id();
    }

    /** Geçerli davetin kime verildiği. */
    Optional<String> invited(String code) {
        return waiting(invite(code), clock.instant()).map(Member::name);
    }

    private Optional<Member> waiting(String invite, Instant now) {
        return db.sql("SELECT id, payload FROM sealed_member WHERE invite = :invite").param("invite", invite)
                .query((r, n) -> open(r.getString("id"), r.getBytes("payload"))).optional()
                .filter(m -> m.open(now) && m.invitedUntil() != null && now.isBefore(CareRules.instant(m.invitedUntil())));
    }

    private Member take(String code, String hash) {
        var now = clock.instant();
        var invite = invite(code);
        var found = new Member[1];
        guard.check(Counter.MEMBERS, () -> {
            found[0] = waiting(invite, now).orElse(null);
            return found[0] != null;
        }, tr("Davet kodu yanlış, kullanılmış veya süresi dolmuş"));
        var member = found[0].joined(now);
        var used = db.sql("UPDATE sealed_member SET password_hash = :hash, invite = NULL, payload = :payload WHERE id = :id AND invite = :invite")
                .param("hash", hash, Types.VARCHAR).param("payload", close(member)).param("id", member.id()).param("invite", invite).update();
        if (used == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, tr("Davet kodu az önce kullanıldı"));
        log.event(member.person(), trKey("Daveti kabul edip katıldı"));
        return member;
    }

    // Paylaşımın yönetimi

    List<View> list(Person viewer) {
        var now = clock.instant();
        return all().stream().sorted(Comparator.comparing((Member m) -> !m.open(now)).thenComparing(m -> normal(m.name()))).map(m -> view(viewer, m, now)).toList();
    }

    private View view(Person viewer, Member m, Instant now) {
        var end = CareRules.instant(m.until());
        var status = m.withdrawnAt() != null ? "withdrawn" : !now.isBefore(end) ? "ended"
                : m.joinedAt() == null ? m.invitedUntil() != null && now.isBefore(CareRules.instant(m.invitedUntil())) ? "invited" : "new"
                : now.isAfter(end.minus(ENDING)) && m.role() != Role.CARER ? "ending" : "active";
        return new View(m.id(), m.name(), m.role(), trOf(m.role().title), m.permissions(), m.until(), status, m.invitedUntil(), mayEdit(viewer, m));
    }

    /** Aynı kimlik yeniden gelirse kişi düzeltilir. İzin değişikliği kişinin ilk isteğinde geçerli olur. */
    void save(Person editor, UUID uuid, Input input) {
        var now = clock.instant();
        check(editor, input, now);
        var limit = plans.caregivers();
        shared.change(SHARED, previous -> {
            var old = find(uuid.toString()).orElse(null);
            if (old == null && all().size() >= MAX_MEMBERS) throw problem(HttpStatus.CONFLICT, tr("En çok {0} kişi eklenebilir", MAX_MEMBERS));
            if (old != null) requireEdit(editor, old);
            var name = input.name().strip();
            if (normal(name).equals(normal(owner().name())) || all().stream().anyMatch(m -> !m.id().equals(uuid.toString()) && m.withdrawnAt() == null && normal(m.name()).equals(normal(name)))) {
                throw problem(HttpStatus.CONFLICT, tr("Bu adda biri var. Girişte ad kullanıldığı için başka bir ad yazın"));
            }
            var member = new Member(uuid.toString(), name, input.role(), input.permissions().stream().distinct().sorted().toList(), CareRules.iso(input.until().toInstant()),
                    old == null ? null : old.invitedUntil(), old == null ? null : old.joinedAt(), old == null ? null : old.withdrawnAt(), old == null ? 0 : old.epoch());
            if (member.open(now) && (old == null || !old.open(now))) requireRoom(limit, member.id(), now);
            db.sql("INSERT INTO sealed_member (id, login, payload) VALUES (:id, :login, :payload) ON CONFLICT (id) DO UPDATE SET login = excluded.login, payload = excluded.payload")
                    .param("id", member.id()).param("login", member.withdrawnAt() == null ? login(name) : null).param("payload", close(member)).update();
            if (old == null) log.event(editor, trKey("{0} eklendi. {1}, bitiş {2}. İzinler: {3}"), summary(name, member));
            else if (!Arrays.equals(summary(name, old), summary(name, member))) log.event(editor, trKey("{0} için paylaşım değişti. {1}, bitiş {2}. İzinler: {3}"), summary(name, member));
            return null;
        });
    }

    /** Kod yalnız bu yanıtta görünür; sunucu özetini saklar. Unutulan şifre de yeni davetle yenilenir. */
    Invite invite(Person editor, UUID id) {
        var now = clock.instant();
        var code = SignInGuard.newCode(CODE);
        var limit = plans.caregivers();
        return shared.change(SHARED, previous -> {
            var old = require(id);
            requireEdit(editor, old);
            // Kodu alan kişinin yerine girebilir; kendisinde olmayan yetkiye böyle ulaşamasın.
            if (!editor.permissions().containsAll(old.permissions())) throw problem(HttpStatus.FORBIDDEN, tr("Sizde olmayan izinleri var; yalnız günlük sahibi davet edebilir"));
            if (!now.isBefore(CareRules.instant(old.until()))) throw problem(HttpStatus.CONFLICT, tr("Erişim süresi dolmuş. Önce bitiş tarihini ileri alın"));
            if (old.withdrawnAt() != null && all().stream().anyMatch(m -> m.withdrawnAt() == null && normal(m.name()).equals(normal(old.name())))) {
                throw problem(HttpStatus.CONFLICT, tr("Bu adda başka biri var. Önce adı değiştirin"));
            }
            if (old.withdrawnAt() != null) requireRoom(limit, old.id(), now);
            var end = CareRules.instant(old.until());
            var member = old.invited(now.plus(INVITE).isBefore(end) ? now.plus(INVITE) : end);
            db.sql("UPDATE sealed_member SET login = :login, password_hash = NULL, invite = :invite, payload = :payload WHERE id = :id")
                    .param("login", login(member.name())).param("invite", invite(code)).param("payload", close(member)).param("id", member.id()).update();
            log.event(editor, trKey("{0} davet edildi"), member.name());
            return new Invite(code.replaceAll("(.{4})(?!$)", "$1-"), member.invitedUntil());
        });
    }

    /** Erişimi süren kişinin süresi uzatılırken bakılmaz: paketi küçülen günlükte kimse dışarıda kalmaz. */
    private void requireRoom(Integer limit, String id, Instant now) {
        if (limit != null && all().stream().filter(m -> !m.id().equals(id) && m.open(now)).count() >= limit) throw Plans.tooManyCaregivers(limit);
    }

    /** Kişi, geçmişte kimin ne gördüğü okunabilsin diye listede kalır. */
    void withdraw(Person editor, UUID id) {
        shared.change(SHARED, previous -> {
            var old = require(id);
            requireEdit(editor, old);
            if (old.withdrawnAt() != null) return null;
            db.sql("UPDATE sealed_member SET login = NULL, password_hash = NULL, invite = NULL, payload = :payload WHERE id = :id")
                    .param("payload", close(old.withdrawn(clock.instant()))).param("id", old.id()).update();
            log.event(editor, trKey("{0} için erişim bitirildi"), old.name());
            return null;
        });
    }

    /** Üye kendi isteğiyle ayrılır; geçmişteki adı kalır. */
    void leave(String id) {
        shared.change(SHARED, previous -> {
            var old = require(UUID.fromString(id));
            if (old.withdrawnAt() != null) return null;
            db.sql("UPDATE sealed_member SET login = NULL, password_hash = NULL, invite = NULL, payload = :payload WHERE id = :id")
                    .param("payload", close(old.withdrawn(clock.instant()))).param("id", old.id()).update();
            log.event(old.person(), trKey("Günlükten ayrıldı"));
            return null;
        });
    }

    void nameOwner(String name) {
        checkName(name);
        shared.change(SHARED, previous -> {
            if (all().stream().anyMatch(m -> m.withdrawnAt() == null && normal(m.name()).equals(normal(name)))) throw problem(HttpStatus.CONFLICT, tr("Bu adda biri var"));
            settings.saveOwnerName(name.strip());
            return null;
        });
    }

    /** Bakım görevi paylaşılabilecek kişiler; günlük sahibi hep başta. */
    List<Person> withTasks() {
        return with(Permission.TASKS);
    }

    /** Erişimi süren ve bu izni olan kişiler; günlük sahibi hep başta. */
    List<Person> with(Permission permission) {
        var now = clock.instant();
        return Stream.concat(Stream.of(owner()), all().stream().filter(m -> m.open(now)).map(Member::person).filter(p -> p.may(permission))
                .sorted(Comparator.comparing(p -> normal(p.name())))).toList();
    }

    void check(Person editor, Input input, Instant now) {
        checkName(input.name());
        require(input.role() != null, tr("Rol seçilmeli"));
        require(input.permissions() != null && !input.permissions().isEmpty() && !input.permissions().contains(null), tr("En az bir izin seçilmeli"));
        for (var p : input.permissions()) {
            require(input.permissions().containsAll(p.needs), tr("\"{0}\" izni şunları da ister: {1}", trOf(p.title), titles(p.needs)));
        }
        require(input.until() != null && input.until().toInstant().isAfter(now), tr("Bitiş zamanı gelecekte olmalı"));
        require(!input.until().toInstant().isAfter(now.plus(input.role().maxDays, ChronoUnit.DAYS)), tr("{0} erişimi en çok {1} gün olabilir", trOf(input.role().title), input.role().maxDays));
        if (editor.isOwner()) return;
        // Paylaşımı yöneten kişi kendisinde olmayan bir yetkiyi veremez ve yöneten kişi sayısını artıramaz.
        var tooMany = input.permissions().stream().filter(p -> p == Permission.SHARING || !editor.may(p)).toList();
        if (!tooMany.isEmpty()) throw problem(HttpStatus.FORBIDDEN, tr("Bu izinleri yalnız günlük sahibi verebilir: {0}", titles(tooMany)));
        if (input.until().toInstant().isAfter(CareRules.instant(editor.until()))) throw problem(HttpStatus.FORBIDDEN, tr("Kendi erişiminizin bitişinden sonrasını veremezsiniz"));
    }

    private static boolean mayEdit(Person editor, Member member) {
        return editor.isOwner() || !editor.id().equals(member.id()) && !member.permissions().contains(Permission.SHARING);
    }

    private static void requireEdit(Person editor, Member member) {
        if (!mayEdit(editor, member)) throw problem(HttpStatus.FORBIDDEN, tr("Bu kişinin paylaşımını yalnız günlük sahibi değiştirebilir"));
    }

    private static void checkName(String name) {
        require(name != null && !name.isBlank() && name.strip().length() <= MAX_NAME, tr("Ad 1 ile 40 karakter arasında olmalı"));
    }

    static String titles(Collection<Permission> permissions) {
        return permissions.stream().sorted().map(p -> trOf(p.title)).collect(Collectors.joining(", "));
    }

    /** Erişim geçmişinde anahtar olarak saklanır; okuyan kişinin dilinde yazılır. */
    private static String[] summary(String name, Member m) {
        return new String[] {name, m.role().title, m.until().substring(0, 16).replace('T', ' '),
                m.permissions().stream().sorted().map(p -> p.title).collect(Collectors.joining(AccessLog.LIST))};
    }

    // Saklama

    /** Erişimi süren kişi. İzinleri şu ankidir. */
    Optional<Person> active(String id) {
        if (Person.OWNER.equals(id)) return Optional.of(owner());
        return find(id).filter(m -> m.joinedAt() != null && m.open(clock.instant())).map(Member::person);
    }

    private List<Member> all() {
        return db.sql("SELECT id, payload FROM sealed_member").query((r, n) -> open(r.getString("id"), r.getBytes("payload"))).list();
    }

    private Optional<Member> find(String id) {
        return db.sql("SELECT id, payload FROM sealed_member WHERE id = :id").param("id", id).query((r, n) -> open(id, r.getBytes("payload"))).optional();
    }

    private Member require(UUID id) {
        return find(id.toString()).orElseThrow(() -> problem(HttpStatus.NOT_FOUND, tr("Kişi yok")));
    }

    private Member open(String id, byte[] sealed) {
        return json.readValue(seal.open("member/" + id, sealed), Member.class);
    }

    private byte[] close(Member member) {
        return seal.close("member/" + member.id(), json.writeValueAsBytes(member));
    }

    private static String principal(Member member) {
        return MEMBER_LOGIN + member.id() + ":" + member.epoch();
    }

    private String login(String name) {
        return seal.id("login/" + normal(name));
    }

    private String invite(String code) {
        return seal.id("invite/" + (code == null ? "" : code.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT)));
    }

    /** "ALİ" ile "ali" aynı addır. */
    private static String normal(String name) {
        return name.strip().replaceAll("\\s+", " ").toLowerCase(Locale.of("tr"));
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw problem(HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException problem(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }
}
