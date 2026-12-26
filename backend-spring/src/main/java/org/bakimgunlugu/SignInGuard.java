package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import io.micrometer.core.instrument.MeterRegistry;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Şifre kuralı ve deneme yanılmanın yavaşlatılması: beş yanlıştan sonra her yanlış 30 saniye bekletir. Sayaç veritabanındadır ve
 * denemeler sırayla yapılır; sunucu kopyalarını dolaşmak veya aynı anda denemek ek hak kazandırmaz.
 */
@Component
class SignInGuard {
    /** Her sayacın kendi tablosu vardır; adlar koddan gelir. */
    enum Counter {
        OWNER("account", "account_attempts"), MEMBERS("members", "member_attempts"), SCREENS("screen-attempts", "screen_attempts");

        private final String subject;
        private final String table;

        Counter(String subject, String table) {
            this.subject = subject;
            this.table = table;
        }
    }

    private static final int MIN_PASSWORD = 12;
    private static final int MAX_PASSWORD = 200;
    private static final int FREE_FAILURES = 5;
    private static final Duration WAIT = Duration.ofSeconds(30);
    private static final String CODE_LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    private record Attempts(int failures, long blockedUntil) {}

    private final JdbcClient db;
    private final SharedState shared;
    private final MeterRegistry meters;
    private final Pbkdf2PasswordEncoder encoder = Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8();

    SignInGuard(JdbcClient db, SharedState shared, MeterRegistry meters) {
        this.db = db;
        this.shared = shared;
        this.meters = meters;
    }

    static void checkNew(String password) {
        if (password == null || password.length() < MIN_PASSWORD || password.length() > MAX_PASSWORD) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, tr("Şifre en az 12 karakter olmalı"));
        }
    }

    String hash(String password) {
        return encoder.encode(password);
    }

    boolean matches(String password, String hash) {
        return password != null && password.length() <= MAX_PASSWORD && encoder.matches(password, hash);
    }

    void check(Counter counter, BooleanSupplier test, String message) {
        // Yanlış deneme de kaydedilsin diye hata, değişiklik bittikten sonra fırlatılır.
        var problem = shared.change(counter.subject, previous -> {
            var attempts = db.sql("SELECT failures, blocked_until FROM " + counter.table)
                    .query((row, n) -> new Attempts(row.getInt("failures"), row.getLong("blocked_until"))).single();
            var now = Instant.now();
            if (now.toEpochMilli() < attempts.blockedUntil()) {
                return Optional.of(new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, tr("Çok fazla yanlış deneme. 30 saniye sonra yeniden deneyin")));
            }
            if (test.getAsBoolean()) {
                save(counter, new Attempts(0, 0));
                return Optional.<ResponseStatusException>empty();
            }
            var failures = attempts.failures() + 1;
            save(counter, new Attempts(failures, failures >= FREE_FAILURES ? now.plus(WAIT).toEpochMilli() : 0));
            return Optional.of(new ResponseStatusException(HttpStatus.FORBIDDEN, message));
        });
        // Şifre deneyen biri varsa metriklerde görünsün.
        meters.counter("account.attempts", "result", problem.map(p -> p.getStatusCode().value() == 429 ? "blocked" : "wrong").orElse("ok")).increment();
        if (problem.isPresent()) throw problem.get();
    }

    private void save(Counter counter, Attempts next) {
        db.sql("UPDATE " + counter.table + " SET failures = :failures, blocked_until = :until")
                .param("failures", next.failures()).param("until", next.blockedUntil()).update();
    }

    /** Karışabilen harf ve rakamlar (I, O, 0, 1) kullanılmaz. */
    static String newCode(int length) {
        var code = new StringBuilder();
        new SecureRandom().ints(length, 0, CODE_LETTERS.length()).forEach(i -> code.append(CODE_LETTERS.charAt(i)));
        return code.toString();
    }
}
