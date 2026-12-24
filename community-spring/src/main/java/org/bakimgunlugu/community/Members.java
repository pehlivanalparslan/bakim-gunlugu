package org.bakimgunlugu.community;

import static org.bakimgunlugu.community.Texts.tr;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Hesap açma, giriş, engelleme ve hesabın silinmesi. */
@Component
class Members {
    static final int MIN_AGE = 15;
    private static final int ADULT_AGE = 18;
    private static final int MIN_PASSWORD = 12;
    private static final int MAX_PASSWORD = 200;
    private static final int FREE_FAILURES = 5;
    private static final Duration WAIT = Duration.ofSeconds(30);
    private static final String LONG_ADULT = "2000-01-01";
    private static final Locale TURKISH = Locale.of("tr");
    private static final Pattern NAME = Pattern.compile("[\\p{L}\\d][\\p{L}\\d ._-]{1,22}[\\p{L}\\d]");
    /** Üye, denetçi veya sağlık çalışanı gibi görünmesin. */
    private static final Pattern MISLEADING = Pattern.compile("(?U)(denet[cç]i|moderat|y[oö]netici|admin|doktor|hem[sş]ire|diyetisyen|eczac|\\bdr\\b)");
    private static final String COLUMNS = "SELECT id, name, adult_from, moderator, suspended_until, suspended_reason FROM member ";

    record NewMember(String name, String password, LocalDate born, boolean rules) {}

    record Author(String id, String name, boolean moderator) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Export(String name, String joinedAt, List<ExportedPost> posts, List<String> blocked) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ExportedPost(String kind, String at, String title, String body, String state) {}

    private final JdbcClient db;
    private final PostRules rules;
    private final Launch launch;
    private final Clock clock;
    private final Pbkdf2PasswordEncoder encoder = Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    /** Bilinmeyen adda da aynı süre harcansın ki yanıt süresi adın kayıtlı olup olmadığını söylemesin. */
    private final String unknownHash = encoder.encode(UUID.randomUUID().toString());

    Members(JdbcClient db, PostRules rules, Launch launch, Clock clock) {
        this.db = db;
        this.rules = rules;
        this.launch = launch;
        this.clock = clock;
    }

    Optional<Member> find(String id) {
        return db.sql(COLUMNS + "WHERE id = :id").param("id", id).query(Member.class).optional();
    }

    /** Örnek kipte şifresiz seçilebilen uydurma kişiler. */
    List<Member> samples() {
        return db.sql(COLUMNS + "WHERE password_hash IS NULL ORDER BY moderator DESC, name").query(Member.class).list();
    }

    static boolean tooYoung(LocalDate born, LocalDate today) {
        return born.plusYears(MIN_AGE).isAfter(today);
    }

    LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), Launch.TURKEY);
    }

    String join(NewMember input) {
        var name = input.name() == null ? "" : input.name().strip().replaceAll("\\s+", " ");
        if (!NAME.matcher(name).matches()) throw Refusal.invalid("name-format", tr("Takma ad 3 ile 24 karakter arasında olmalı; harf, rakam, boşluk, nokta ve tire içerebilir"));
        if (MISLEADING.matcher(key(name)).find()) throw Refusal.invalid("name-misleading", tr("Denetçi veya sağlık çalışanı izlenimi veren takma ad kullanılamaz"));
        rules.checkName(name);
        if (input.password() == null || input.password().length() < MIN_PASSWORD || input.password().length() > MAX_PASSWORD) throw Refusal.invalid("password-short", tr("Şifre en az 12 karakter olmalı"));
        if (!input.rules()) throw Refusal.invalid("rules", tr("Kuralları kabul etmeden hesap açılamaz"));
        var today = today();
        if (input.born() == null || input.born().isAfter(today) || input.born().isBefore(today.minusYears(120))) throw Refusal.invalid("born", tr("Doğum tarihini kontrol edin"));
        if (tooYoung(input.born(), today)) throw Refusal.forbidden("too-young", tr("Topluluk 15 yaşından küçüklere açık değildir. Anne veya babanız kendi adına katılabilir"));
        var adult = input.born().plusYears(ADULT_AGE);
        if (adult.isAfter(today) && !launch.youth()) throw Refusal.forbidden("adults-only", tr("Topluluk şu an yalnız 18 yaş ve üstüne açık"));
        var id = UUID.randomUUID().toString();
        add(id, name, encoder.encode(input.password()), adult.isAfter(today) ? adult.toString() : LONG_ADULT, false);
        return id;
    }

    void add(String id, String name, String hash, String adultFrom, boolean moderator) {
        var added = db.sql("INSERT INTO member (id, name, name_key, password_hash, adult_from, moderator, joined_at) VALUES (:id, :name, :key, :hash, :adult, :moderator, :now) ON CONFLICT DO NOTHING")
                .param("id", id).param("name", name).param("key", key(name)).param("hash", hash).param("adult", adultFrom).param("moderator", moderator ? 1 : 0)
                .param("now", clock.millis()).update();
        if (added == 0) throw new Refusal(HttpStatus.CONFLICT, "name-taken", tr("Bu takma ad kullanılıyor, başka bir ad yazın"));
    }

    /** Hata iletisi adın kayıtlı olup olmadığını söylemez. Beş yanlıştan sonra her yanlış 30 saniye bekletir. */
    String verify(String name, String password) {
        record Row(String id, String passwordHash, int failures, long blockedUntil) {}
        var row = db.sql("SELECT id, password_hash, failures, blocked_until FROM member WHERE name_key = :key AND password_hash IS NOT NULL")
                .param("key", key(name == null ? "" : name)).query(Row.class).optional().orElse(new Row(null, unknownHash, 0, 0));
        if (clock.millis() < row.blockedUntil()) throw new Refusal(HttpStatus.TOO_MANY_REQUESTS, "wait", tr("Çok fazla yanlış deneme. 30 saniye sonra yeniden deneyin"));
        var right = password != null && password.length() <= MAX_PASSWORD && encoder.matches(password, row.passwordHash()) && row.id() != null;
        db.sql("UPDATE member SET failures = CASE WHEN :right = 1 THEN 0 ELSE failures + 1 END, blocked_until = CASE WHEN :right = 0 AND failures + 1 >= :free THEN :until ELSE 0 END WHERE id = :id")
                .param("right", right ? 1 : 0).param("free", FREE_FAILURES).param("until", clock.millis() + WAIT.toMillis()).param("id", row.id()).update();
        if (!right) throw Refusal.forbidden("wrong-login", tr("Takma ad veya şifre yanlış"));
        return row.id();
    }

    /**
     * Hesap, yazılar, engeller ve oturum hemen silinir. Başkalarının cevap verdiği sorunun yalnız kabı kalır. Karar bekleyen bildirimin
     * kopyası, silerek denetimden kaçılamasın diye karara kadar durur.
     */
    @Transactional
    void delete(Member me, String password) {
        var hash = db.sql("SELECT password_hash FROM member WHERE id = :id").param("id", me.id()).query((r, n) -> Optional.ofNullable(r.getString(1))).single();
        if (hash.isPresent() && (password == null || password.length() > MAX_PASSWORD || !encoder.matches(password, hash.get()))) throw Refusal.forbidden("wrong-password", tr("Şifre yanlış"));
        db.sql("UPDATE post SET title = NULL, body = '', author_id = NULL, topic = 'other', urgent = 0, dose = 0 WHERE author_id = :id AND kind = 'question' "
                + "AND EXISTS (SELECT 1 FROM post a WHERE a.question_id = post.id AND (a.author_id IS NULL OR a.author_id <> :id))").param("id", me.id()).update();
        db.sql("DELETE FROM post WHERE author_id = :id").param("id", me.id()).update();
        db.sql("DELETE FROM block WHERE blocker_id = :id OR blocked_id = :id").param("id", me.id()).update();
        db.sql("DELETE FROM duty WHERE member_id = :id").param("id", me.id()).update();
        db.sql("DELETE FROM meeting_removed WHERE member_id = :id").param("id", me.id()).update();
        db.sql("UPDATE report SET reporter_id = NULL WHERE reporter_id = :id").param("id", me.id()).update();
        db.sql("DELETE FROM report WHERE member_id = :id AND decided_at IS NOT NULL").param("id", me.id()).update();
        db.sql("DELETE FROM member WHERE id = :id").param("id", me.id()).update();
    }

    Export export(Member me) {
        var joined = db.sql("SELECT joined_at FROM member WHERE id = :id").param("id", me.id()).query(Long.class).single();
        var posts = db.sql("SELECT kind, created_at, title, body, state FROM post WHERE author_id = :id ORDER BY created_at").param("id", me.id())
                .query((r, n) -> new ExportedPost(r.getString(1), Times.iso(r.getLong(2)), r.getString(3), r.getString(4), r.getString(5))).list();
        return new Export(me.name(), Times.iso(joined), posts, blocked(me).stream().map(Author::name).toList());
    }

    // Engelleme iki yönlüdür: iki kişi birbirinin yazılarını görmez ve cevaplayamaz.

    void block(Member me, String id) {
        var other = find(id).orElseThrow(Refusal::missing);
        if (other.moderator() || other.id().equals(me.id())) throw Refusal.forbidden("cannot-block", tr("Denetçi engellenemez. Bir denetçiyle ilgili sorunu iletişim adresine yazın"));
        db.sql("INSERT INTO block (blocker_id, blocked_id) VALUES (:me, :other) ON CONFLICT DO NOTHING").param("me", me.id()).param("other", id).update();
    }

    void unblock(Member me, String id) {
        db.sql("DELETE FROM block WHERE blocker_id = :me AND blocked_id = :other").param("me", me.id()).param("other", id).update();
    }

    List<Author> blocked(Member me) {
        return db.sql("SELECT m.id, m.name, m.moderator FROM block b JOIN member m ON m.id = b.blocked_id WHERE b.blocker_id = :me ORDER BY m.name").param("me", me.id()).query(Author.class).list();
    }

    /** Toplantıda sesi karşılıklı kapalı kalacak kişiler. */
    List<String> silenced(Member me) {
        return db.sql("SELECT blocked_id FROM block WHERE blocker_id = :me UNION SELECT blocker_id FROM block WHERE blocked_id = :me").param("me", me.id()).query(String.class).list();
    }

    /** "ALİ" ile "ali" aynı addır. */
    private static String key(String name) {
        return name.strip().replaceAll("\\s+", " ").toLowerCase(TURKISH);
    }
}
