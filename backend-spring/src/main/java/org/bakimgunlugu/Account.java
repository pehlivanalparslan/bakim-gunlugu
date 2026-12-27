package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.Optional;
import org.bakimgunlugu.SignInGuard.Counter;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Günlük sahibinin hesabı; davet ettiği kişiler Members'tadır. Hesap yokken yalnız kurulum kodunu bilen hesap açabilir: evde kodu
 * sunucu yazar, bulutta kuran kişi belirler.
 */
@Component
class Account {
    private static final int SETUP_CODE = 10;
    private static final int MIN_SETUP_CODE = 16;

    private final JdbcClient db;
    private final SignInGuard guard;
    private final String setupCode;

    Account(JdbcClient db, SignInGuard guard, Mode mode, CurrentDiary current, @Value("${diary.setup-code}") String givenCode, @Value("${diary.reset-password}") boolean reset) {
        this.db = db;
        this.guard = guard;
        if (!mode.personal()) {
            setupCode = "";
            return;
        }
        if (reset) {
            current.run(CurrentDiary.MAIN, () -> {
                db.sql("DELETE FROM account").update();
                db.sql("DELETE FROM spring_session").update();
            });
        }
        // Kopyalar aynı kodu bilmeli ve kod merkezi günlüğe yazılmamalı.
        if (mode.behindProxy() && givenCode.strip().length() < MIN_SETUP_CODE) {
            throw new IllegalStateException("diary.setup-code en az " + MIN_SETUP_CODE + " karakter olmalı");
        }
        setupCode = givenCode.isBlank() ? SignInGuard.newCode(SETUP_CODE) : givenCode.strip().toUpperCase(Locale.ROOT);
        if (givenCode.isBlank() && !current.in(CurrentDiary.MAIN, this::exists)) {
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
        if (exists()) throw new ResponseStatusException(HttpStatus.CONFLICT, tr("Şifre zaten belirlenmiş"));
        guard.check(Counter.OWNER, () -> isSetupCode(code), tr("Kurulum kodu yanlış"));
        SignInGuard.checkNew(password);
        var added = db.sql("INSERT INTO account (id, password_hash) VALUES (1, :hash) ON CONFLICT (id) DO NOTHING")
                .param("hash", guard.hash(password)).update();
        if (added == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, tr("Şifre zaten belirlenmiş"));
    }

    boolean isSetupCode(String code) {
        return !setupCode.isEmpty() && code != null && MessageDigest.isEqual(bytes(setupCode), bytes(code.strip().toUpperCase(Locale.ROOT)));
    }

    void verify(String password) {
        guard.check(Counter.OWNER, () -> hash().filter(h -> guard.matches(password, h)).isPresent(), tr("Şifre yanlış"));
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
