package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * E-posta adresine giriş kodu gönderir. Adresin kayıtlı olup olmadığı yanıttan, yanıtın süresinden ve sınırlardan anlaşılmaz: kayıtsız
 * adres için de istek aynı biçimde sayılır ve yanıtlanır, yalnız posta gitmez.
 */
@Component
class SignInMail {
    private static final Logger LOG = LoggerFactory.getLogger(SignInMail.class);
    private static final Duration HOUR = Duration.ofHours(1);
    private static final Duration DAY = Duration.ofDays(1);
    private static final int PER_ADDRESS = 5;
    private static final int PER_SOURCE = 20;
    private static final int TIMEOUT_MS = 8000;

    private final JavaMailSenderImpl sender;
    private final String from;
    private final int dailyLimit;
    private final Duration replyAfter;
    private final Diaries diaries;
    private final Clock clock;
    private final JdbcClient db;

    SignInMail(DataSource main, Diaries diaries, Clock clock, @Value("${sign-in.mail-host}") String host, @Value("${sign-in.mail-port}") int port,
            @Value("${sign-in.mail-user}") String user, @Value("${sign-in.mail-password}") String password, @Value("${sign-in.mail-from}") String from,
            @Value("${sign-in.mail-encrypted}") boolean encrypted, @Value("${sign-in.mail-daily-limit}") int dailyLimit, @Value("${sign-in.mail-reply-after}") Duration replyAfter) {
        this.diaries = diaries;
        this.clock = clock;
        this.from = from;
        this.dailyLimit = dailyLimit;
        this.replyAfter = replyAfter;
        db = JdbcClient.create(main);
        if (host.isBlank()) {
            sender = null;
            return;
        }
        if (from.isBlank()) throw new IllegalStateException("sign-in.mail-from de gerekir");
        sender = new JavaMailSenderImpl();
        sender.setHost(host);
        sender.setPort(port);
        sender.setDefaultEncoding(StandardCharsets.UTF_8.name());
        var settings = sender.getJavaMailProperties();
        if (!user.isBlank()) {
            sender.setUsername(user);
            sender.setPassword(password);
            settings.setProperty("mail.smtp.auth", "true");
        }
        // Şifresiz bağlantıya düşmez; kapatmak yalnız testler içindir.
        if (encrypted) {
            settings.setProperty(port == 465 ? "mail.smtp.ssl.enable" : "mail.smtp.starttls.required", "true");
            settings.setProperty("mail.smtp.ssl.checkserveridentity", "true");
        }
        for (var step : new String[] {"connectiontimeout", "timeout", "writetimeout"}) settings.setProperty("mail.smtp." + step, String.valueOf(TIMEOUT_MS));
    }

    boolean ready() {
        return sender != null;
    }

    static String checkedAddress(String address) {
        var normal = address == null ? "" : Identities.normalEmail(address);
        if (normal.length() > 254 || !normal.matches("[a-z0-9._%+'-]{1,64}@[a-z0-9-]+(\\.[a-z0-9-]+)+")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, tr("E-posta adresi geçerli değil"));
        }
        return normal;
    }

    static String newCode() {
        return "%08d".formatted(new SecureRandom().nextInt(100_000_000));
    }

    /** wanted: posta gerçekten gidecek mi; isteyen bunu öğrenemez. */
    void ask(String address, String source, String code, boolean wanted) {
        var started = System.nanoTime();
        var now = clock.instant();
        db.sql("DELETE FROM server_mail WHERE asked_at < :old").param("old", now.minus(DAY).toEpochMilli()).update();
        var addressId = diaries.seal().id("mail/" + address);
        var sourceId = diaries.seal().id("mail-source/" + source);
        var hour = now.minus(HOUR).toEpochMilli();
        if (count("address = :value", addressId, hour) >= PER_ADDRESS || count("source = :value", sourceId, hour) >= PER_SOURCE) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, tr("Çok fazla kod istendi. Bir saat sonra yeniden deneyin"));
        }
        if (db.sql("SELECT COUNT(*) FROM server_mail WHERE sent = 1").query(Integer.class).single() >= dailyLimit) {
            LOG.warn("Günlük e-posta sınırı doldu");
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, tr("Bugün gönderilebilecek e-posta sayısı doldu. Yarın yeniden deneyin"));
        }
        db.sql("INSERT INTO server_mail (address, source, asked_at, sent) VALUES (:address, :source, :now, :sent)").param("address", addressId).param("source", sourceId)
                .param("now", now.toEpochMilli()).param("sent", wanted ? 1 : 0).update();
        if (wanted) send(address, code);
        try {
            // Gönderme süresi, posta gitmeyen adresi ele vermesin. Arka planda gönderilmez: Cloud Run yanıttan sonra işlemciyi durdurur.
            var left = replyAfter.minusNanos(System.nanoTime() - started);
            if (left.isPositive()) Thread.sleep(left);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private int count(String condition, String value, long since) {
        return db.sql("SELECT COUNT(*) FROM server_mail WHERE " + condition + " AND asked_at > :since").param("value", value).param("since", since).query(Integer.class).single();
    }

    private void send(String address, String code) {
        var mail = new SimpleMailMessage();
        mail.setFrom(from);
        mail.setTo(address);
        mail.setSubject(tr("Bakım Günlüğü doğrulama kodu"));
        mail.setText(tr("Doğrulama kodunuz: {0}\n\nKod {1} dakika geçerlidir ve yalnız kodu istediğiniz ekranda yazılır. Kimseye söylemeyin; biz de sormayız.\n\nKodu siz istemediyseniz bu e-postayı silin, hesabınızda bir şey değişmez.",
                code.substring(0, 4) + " " + code.substring(4), Proofs.LIFE.toMinutes()));
        try {
            sender.send(mail);
        } catch (MailException e) {
            // Yanıt değişmez: hata yalnız kayıtlı adreste oluştuğu için adresi ele verirdi. Adres günlüğe yazılmaz.
            LOG.error("Giriş kodu gönderilemedi: {}", e.getClass().getSimpleName());
        }
    }
}
