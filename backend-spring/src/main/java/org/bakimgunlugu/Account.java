package org.bakimgunlugu;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Günlüğün tek hesabı. Hesap yokken yalnız sunucu günlüğündeki kurulum kodunu gören hesap açabilir. */
@Component
class Account {
    private static final int MIN_PASSWORD = 12;
    private static final int MAX_PASSWORD = 200;
    private static final int FREE_FAILURES = 5;
    private static final Duration WAIT = Duration.ofSeconds(30);
    private static final String CODE_LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    private final JdbcClient db;
    private final Pbkdf2PasswordEncoder encoder = Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    private String hash;
    private String setupCode;
    private int failures;
    private Instant blockedUntil = Instant.MIN;

    Account(JdbcClient db, Mode mode, @Value("${diary.reset-password}") boolean reset) {
        this.db = db;
        if (!mode.personal()) return;
        if (reset) db.sql("DELETE FROM account").update();
        hash = db.sql("SELECT password_hash FROM account").query(String.class).optional().orElse(null);
        if (hash == null) {
            setupCode = newCode();
            LoggerFactory.getLogger(Account.class).warn("Henüz şifre yok. Kurulum kodu: {}", setupCode);
        }
    }

    synchronized boolean exists() {
        return hash != null;
    }

    synchronized void create(String code, String password) {
        if (hash != null) throw new ResponseStatusException(HttpStatus.CONFLICT, "Şifre zaten belirlenmiş");
        check(() -> code != null && MessageDigest.isEqual(bytes(setupCode), bytes(code.strip().toUpperCase(Locale.ROOT))), "Kurulum kodu yanlış");
        if (password == null || password.length() < MIN_PASSWORD || password.length() > MAX_PASSWORD) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Şifre en az 12 karakter olmalı");
        }
        var next = encoder.encode(password);
        db.sql("INSERT INTO account (id, password_hash) VALUES (1, :hash)").param("hash", next).update();
        hash = next;
        setupCode = null;
    }

    synchronized void verify(String password) {
        check(() -> hash != null && password != null && password.length() <= MAX_PASSWORD && encoder.matches(password, hash), "Şifre yanlış");
    }

    /** Deneme yanılmayı yavaşlatır: beş yanlıştan sonra her yanlış 30 saniye bekletir. */
    private void check(BooleanSupplier test, String message) {
        if (Instant.now().isBefore(blockedUntil)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Çok fazla yanlış deneme. 30 saniye sonra yeniden deneyin");
        }
        if (test.getAsBoolean()) {
            failures = 0;
            return;
        }
        if (++failures >= FREE_FAILURES) blockedUntil = Instant.now().plus(WAIT);
        throw new ResponseStatusException(HttpStatus.FORBIDDEN, message);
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
