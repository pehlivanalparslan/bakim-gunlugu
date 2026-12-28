package org.bakimgunlugu;

import java.time.Clock;
import java.util.Optional;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Televizyon ekranının hangi günlüğü gösterdiği. Ekranın oturumu olmadığı için birden çok günlüklü sunucuda günlüğü çerezindeki
 * anahtar söyler: "günlük.anahtar". Anahtar yalnız o günlüğün kendi tablosunda aranır; günlük adını değiştirmek başka günlüğü açmaz.
 */
@Component
class ScreenDiaries {
    private final CurrentDiary current;
    private final Diaries diaries;
    private final Clock clock;
    private final JdbcClient db;

    ScreenDiaries(DataSource main, CurrentDiary current, Diaries diaries, Clock clock) {
        this.current = current;
        this.diaries = diaries;
        this.clock = clock;
        db = JdbcClient.create(main);
    }

    /** Ekranın günlüğünde çalışır. Çerez yoksa, bozuksa veya günlük silindiyse boştur. */
    <T> Optional<T> in(String cookie, Function<String, T> work) {
        if (cookie == null) return Optional.empty();
        if (!current.many()) return Optional.ofNullable(work.apply(cookie));
        var parts = cookie.split("\\.", 2);
        if (parts.length != 2 || !diaries.exists(parts[0])) return Optional.empty();
        return Optional.ofNullable(diaries.in(parts[0], () -> work.apply(parts[1])));
    }

    /** Kodu bir kez kullanır; ekranın saklayacağı çerezi verir. Yanlış kodda `pair` kendi hatasını verir. */
    String pair(String code, Function<String, String> pair) {
        if (!current.many()) return pair.apply(code);
        var id = codeId(code);
        var diary = db.sql("SELECT diary FROM server_screen_code WHERE code = :code AND expires > :now").param("code", id).param("now", clock.millis())
                .query(String.class).optional().orElseThrow(Screens::wrongCode);
        var token = diaries.in(diary, () -> pair.apply(code));
        db.sql("DELETE FROM server_screen_code WHERE code = :code").param("code", id).update();
        return diary + "." + token;
    }

    void remember(Screens.Code screen) {
        if (!current.many()) return;
        db.sql("DELETE FROM server_screen_code WHERE expires <= :now").param("now", clock.millis()).update();
        db.sql("INSERT INTO server_screen_code (code, diary, expires) VALUES (:code, :diary, :expires)").param("code", codeId(screen.code())).param("diary", current.id())
                .param("expires", CareRules.instant(screen.validUntil()).toEpochMilli()).update();
    }

    private String codeId(String code) {
        return diaries.seal().id("screen-code/" + Screens.plain(code));
    }
}
