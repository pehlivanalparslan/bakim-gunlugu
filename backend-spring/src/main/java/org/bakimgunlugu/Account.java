package org.bakimgunlugu;

import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Günlüğün tek hesabı. Hesap yokken yalnız kurulum kodunu bilen hesap açabilir: evde kodu sunucu yazar, bulutta kuran kişi belirler. */
@Component
class Account {
    private static final int MIN_PASSWORD = 12;
    private static final int MAX_PASSWORD = 200;
    private static final int FREE_FAILURES = 5;
    private static final Duration WAIT = Duration.ofSeconds(30);
    private static final String CODE_LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    private static final int MIN_SETUP_CODE = 16;
    private static final String SHARED = "account";

    private record Attempts(int failures, long blockedUntil) {}

    private final JdbcClient db;
    private final SharedState shared;
    private final MeterRegistry meters;
    private final Pbkdf2PasswordEncoder encoder = Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    private final String setupCode;

    Account(JdbcClient db, SharedState shared, MeterRegistry meters, Mode mode, @Value("${diary.setup-code}") String givenCode, @Value("${diary.reset-password}") boolean reset) {
        this.db = db;
        this.shared = shared;
        this.meters = meters;
        if (!mode.personal()) {
            setupCode = "";
            return;
        }
        if (reset) {
            db.sql("DELETE FROM account").update();
            db.sql("DELETE FROM spring_session").update();
        }
        // Kopyalar aynı kodu bilmeli ve kod merkezi günlüğe yazılmamalı.
        if (mode.behindProxy() && givenCode.strip().length() < MIN_SETUP_CODE) {
            throw new IllegalStateException("diary.setup-code en az " + MIN_SETUP_CODE + " karakter olmalı");
        }
        setupCode = givenCode.isBlank() ? newCode() : givenCode.strip().toUpperCase(Locale.ROOT);
        if (givenCode.isBlank() && !exists()) {
            LoggerFactory.getLogger(Account.class).warn("Henüz şifre yok. Kurulum kodu: {}", setupCode);
        }
    }

    boolean exists() {
        return hash().isPresent();
    }

    private Optional<String> hash() {
        return db.sql("SELECT password_hash FROM account").query(String.class).optional();
    }

    void create(String code, String password) {
        if (exists()) throw new ResponseStatusException(HttpStatus.CONFLICT, "Şifre zaten belirlenmiş");
        check(() -> code != null && MessageDigest.isEqual(bytes(setupCode), bytes(code.strip().toUpperCase(Locale.ROOT))), "Kurulum kodu yanlış");
        if (password == null || password.length() < MIN_PASSWORD || password.length() > MAX_PASSWORD) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Şifre en az 12 karakter olmalı");
        }
        var added = db.sql("INSERT INTO account (id, password_hash) VALUES (1, :hash) ON CONFLICT (id) DO NOTHING")
                .param("hash", encoder.encode(password)).update();
        if (added == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Şifre zaten belirlenmiş");
    }

    void verify(String password) {
        check(() -> password != null && password.length() <= MAX_PASSWORD && hash().filter(h -> encoder.matches(password, h)).isPresent(), "Şifre yanlış");
    }

    /**
     * Deneme yanılmayı yavaşlatır: beş yanlıştan sonra her yanlış 30 saniye bekletir. Sayaç veritabanındadır ve denemeler sırayla
     * yapılır; sunucu kopyalarını dolaşmak veya aynı anda denemek ek hak kazandırmaz.
     */
    private void check(BooleanSupplier test, String message) {
        // Yanlış deneme de kaydedilsin diye hata, değişiklik bittikten sonra fırlatılır.
        var problem = shared.change(SHARED, previous -> {
            var attempts = db.sql("SELECT failures, blocked_until FROM account_attempts")
                    .query((row, n) -> new Attempts(row.getInt("failures"), row.getLong("blocked_until"))).single();
            var now = Instant.now();
            if (now.toEpochMilli() < attempts.blockedUntil()) {
                return Optional.of(new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Çok fazla yanlış deneme. 30 saniye sonra yeniden deneyin"));
            }
            if (test.getAsBoolean()) {
                save(new Attempts(0, 0));
                return Optional.<ResponseStatusException>empty();
            }
            var failures = attempts.failures() + 1;
            save(new Attempts(failures, failures >= FREE_FAILURES ? now.plus(WAIT).toEpochMilli() : 0));
            return Optional.of(new ResponseStatusException(HttpStatus.FORBIDDEN, message));
        });
        // Şifre deneyen biri varsa metriklerde görünsün.
        meters.counter("account.attempts", "result", problem.map(p -> p.getStatusCode().value() == 429 ? "blocked" : "wrong").orElse("ok")).increment();
        if (problem.isPresent()) throw problem.get();
    }

    private void save(Attempts next) {
        db.sql("UPDATE account_attempts SET failures = :failures, blocked_until = :until")
                .param("failures", next.failures()).param("until", next.blockedUntil()).update();
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static String newCode() {
        var code = new StringBuilder();
        new SecureRandom().ints(10, 0, CODE_LETTERS.length()).forEach(i -> code.append(CODE_LETTERS.charAt(i)));
        return code.toString();
    }
}
