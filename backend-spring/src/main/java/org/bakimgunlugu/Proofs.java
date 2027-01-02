package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;
import javax.sql.DataSource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Kişinin bir Google veya Apple hesabının ya da e-posta adresinin sahibi olduğunun kanıtı. Sonuç bir bilettir: 15 dakika geçer, bir kez
 * kullanılır ve yalnız doğrulamayı başlatan cihazın gizli değeriyle (verifier) birlikte işe yarar. Başkasına gönderilen veya ele geçen
 * bilet bu yüzden tek başına kimseyi içeri almaz.
 */
@Component
class Proofs {
    static final Duration LIFE = Duration.ofMinutes(15);
    private static final int CODE_TRIES = 5;

    /** Kişi sağlayıcının sayfasındadır. app: sonuç telefon uygulamasına döner. */
    record Started(String provider, String challenge, boolean app, String nonce, String providerVerifier) {}

    /** emailSure: adres bugün bu kişinindir. secret: Apple'ın yenileme anahtarı. */
    record Proven(String provider, String subject, String email, boolean emailSure, String name, String secret) {}

    /** İstemcinin elindeki bilet. */
    record Ticket(String ticket, String verifier) {}

    private record Waiting(String challenge, String code, Proven proven) {}

    private final Diaries diaries;
    private final JsonMapper json;
    private final Clock clock;
    private final JdbcClient db;

    Proofs(DataSource main, Diaries diaries, JsonMapper json, Clock clock) {
        this.diaries = diaries;
        this.json = json;
        this.clock = clock;
        db = JdbcClient.create(main);
    }

    /** Sağlayıcıya gönderilen ve ondan geri gelen değer. */
    String start(Started started) {
        return save("start/", started);
    }

    /** Yanıt bir kez kullanılır. */
    Optional<Started> returned(String state) {
        if (state == null) return Optional.empty();
        var id = id("start/", state);
        var started = find(id, Started.class);
        return started.isPresent() && delete(id) ? started : Optional.empty();
    }

    String prove(String challenge, Proven proven) {
        return save("ticket/", new Waiting(challenge, null, proven));
    }

    /** Adres, kod yazılınca kanıtlanmış olur. */
    String awaitCode(String challenge, String code, String address) {
        return save("ticket/", new Waiting(challenge, code, new Proven(Identities.EMAIL, address, address, true, null, null)));
    }

    void enterCode(Ticket ticket, String code) {
        var id = id("ticket/", ticket.ticket());
        var waiting = open(id, ticket);
        if (waiting.code() == null) return;
        // Hak, koda bakılmadan önce düşülür; aynı anda gelen denemeler ek hak kazandırmaz.
        if (db.sql("UPDATE server_proof SET failures = failures + 1 WHERE id = :id AND failures < " + CODE_TRIES).param("id", id).update() == 0) {
            throw problem(tr("Kod çok kez yanlış yazıldı. Yeni bir kod isteyin"));
        }
        if (code == null || !same(waiting.code(), code.replaceAll("\\D", ""))) throw problem(tr("Kod yanlış"));
        var proven = new Waiting(waiting.challenge(), null, waiting.proven());
        db.sql("UPDATE server_proof SET payload = :payload WHERE id = :id").param("payload", close(id, proven)).param("id", id).update();
    }

    /** Bileti tüketmez: hesabı olmayan kişi aynı biletle kayıt formunu doldurur. */
    Proven look(Ticket ticket) {
        var waiting = open(id("ticket/", ticket.ticket()), ticket);
        if (waiting.code() != null) throw problem(tr("Önce e-postanıza gelen kodu yazın"));
        return waiting.proven();
    }

    /** İki istek aynı bileti kullanırsa ikincisi hata alır. Veritabanı işlemi içinde çağrılırsa hata bileti geri verir. */
    void spend(Ticket ticket) {
        if (!delete(id("ticket/", ticket.ticket()))) throw expired();
    }

    private Waiting open(String id, Ticket ticket) {
        return find(id, Waiting.class).filter(w -> ticket.verifier() != null && same(w.challenge(), challenge(ticket.verifier()))).orElseThrow(Proofs::expired);
    }

    private String save(String kind, Object value) {
        db.sql("DELETE FROM server_proof WHERE expires <= :now").param("now", clock.millis()).update();
        var secret = secret();
        var id = id(kind, secret);
        db.sql("INSERT INTO server_proof (id, expires, failures, payload) VALUES (:id, :expires, 0, :payload)").param("id", id)
                .param("expires", clock.instant().plus(LIFE).toEpochMilli()).param("payload", close(id, value)).update();
        return secret;
    }

    private <T> Optional<T> find(String id, Class<T> type) {
        return db.sql("SELECT payload FROM server_proof WHERE id = :id AND expires > :now").param("id", id).param("now", clock.millis())
                .query((row, n) -> json.readValue(diaries.seal().open("proof/" + id, row.getBytes("payload")), type)).optional();
    }

    private boolean delete(String id) {
        return db.sql("DELETE FROM server_proof WHERE id = :id").param("id", id).update() == 1;
    }

    private byte[] close(String id, Object value) {
        return diaries.seal().close("proof/" + id, json.writeValueAsBytes(value));
    }

    private String id(String kind, String secret) {
        return diaries.seal().id("proof/" + kind + secret);
    }

    /** Adreste kullanılabilen 256 bitlik rastgele değer. */
    static String secret() {
        var bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** PKCE'deki (RFC 7636) S256 ile aynıdır. */
    static String challenge(String verifier) {
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    static void checkChallenge(String challenge) {
        if (challenge == null || !challenge.matches("[A-Za-z0-9_-]{43}")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, tr("Uygulamayı güncelleyip yeniden deneyin"));
    }

    private static boolean same(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    private static ResponseStatusException expired() {
        return problem(tr("Doğrulamanın süresi doldu veya bu cihazda başlamadı. Baştan başlayın"));
    }

    private static ResponseStatusException problem(String message) {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, message);
    }
}
