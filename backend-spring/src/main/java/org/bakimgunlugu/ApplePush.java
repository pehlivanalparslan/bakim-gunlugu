package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * iPhone'daki canlı etkinliği Apple'ın bildirim hizmetiyle (APNs) günceller. Güncellemeler bir yayın kanalına gider:
 * telefon kanala bir kez abone olur, etkinlik yenilenince sunucuya yeni anahtar yollaması gerekmez.
 * Anahtar, ücretli Apple Developer üyeliğiyle alınır; ayarlanmadıysa bu özellik kapalıdır.
 */
@Component
class ApplePush {
    /** Swift'teki GlucoseActivityAttributes. */
    private static final String ATTRIBUTES = "GlucoseActivityAttributes";
    /** Swift, tarihleri 1 Ocak 2001'den başlayan saniyeyle okur. */
    private static final long SWIFT_EPOCH = 978_307_200;
    /** Apple anahtarın 20 dakikadan sık yenilenmesini ve 60 dakikadan eski olmasını reddeder. */
    private static final Duration TOKEN_AGE = Duration.ofMinutes(40);

    static class Rejected extends IOException {
        final int status;

        Rejected(int status, String reason) {
            super("Apple bildirimi reddetti: " + status + " " + reason);
            this.status = status;
        }
    }

    /** Rahatsız Etme sırasında da görünmesi istenen uyarı iki üst düzeydedir; Apple'ın izni yoksa olağan bildirim olarak gelir. */
    enum Level {
        USUAL("active"), URGENT("time-sensitive");

        private final String apple;

        Level(String apple) {
            this.apple = apple;
        }
    }

    /** diary: birden çok günlüklü sunucuda hangi günlük için olduğu; uygulama yanıtı oraya yazar. id: telefondaki aynı adlı bildirimin yerine geçer. critical: Apple izin verdiyse sessizde de çalar. answer: "Ben ilgileniyorum" düğmesi. */
    record Alert(String diary, String id, String title, String text, Level level, boolean critical, boolean answer) {}

    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_2).connectTimeout(Duration.ofSeconds(10)).build();
    private final JsonMapper json;
    private final String keyId;
    private final String teamId;
    private final String app;
    private final String sendUrl;
    private final String channelUrl;
    private final boolean critical;
    private final PrivateKey key;
    private String token;
    private Instant tokenMade = Instant.MIN;

    ApplePush(JsonMapper json, @Value("${push.apple-key-file}") String file, @Value("${push.apple-key-id}") String keyId,
            @Value("${push.apple-team-id}") String teamId, @Value("${push.apple-app}") String app,
            @Value("${push.apple-send-url}") String sendUrl, @Value("${push.apple-channel-url}") String channelUrl,
            @Value("${push.critical}") boolean critical)
            throws IOException, GeneralSecurityException {
        this.json = json;
        this.keyId = keyId;
        this.teamId = teamId;
        this.app = app;
        this.sendUrl = sendUrl;
        this.channelUrl = channelUrl;
        this.critical = critical;
        if (file.isBlank()) {
            key = null;
            return;
        }
        if (keyId.isBlank() || teamId.isBlank()) throw new IllegalStateException("push.apple-key-id ve push.apple-team-id de gerekir");
        key = readKey(Files.readString(Path.of(file)));
    }

    /** Apple'dan indirilen .p8 dosyasının içeriği. */
    static PrivateKey readKey(String text) throws GeneralSecurityException {
        return KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(text.replaceAll("-----[A-Z ]+-----|\\s", ""))));
    }

    boolean ready() {
        return key != null;
    }

    /** Çevrimdışı telefon için son mesajı saklayan kanal. */
    String createChannel() throws IOException, InterruptedException {
        var reply = send(channelUrl + "/1/apps/" + app + "/channels", Map.of("message-storage-policy", 1, "push-type", "LiveActivity"), Map.of());
        return reply.headers().firstValue("apns-channel-id").orElseThrow(() -> new Rejected(reply.statusCode(), "kanal kimliği yok"));
    }

    void update(String channel, LiveReading.State state) throws IOException, InterruptedException {
        broadcast(channel, state, aps("update", state));
    }

    /** Süresi dolmak üzere olan etkinliği ekrandan kaldırır. */
    void end(String channel, LiveReading.State state) throws IOException, InterruptedException {
        var aps = aps("end", state);
        aps.put("dismissal-date", 1);
        broadcast(channel, state, aps);
    }

    /** Uygulama açılmadan yeni etkinlik başlatır. Apple bunun için görünür bir bildirim ister. */
    void start(String startToken, String channel, String person, LiveReading.State state) throws IOException, InterruptedException {
        var attributes = new LinkedHashMap<String, Object>();
        if (person != null) attributes.put("person", person);
        attributes.put("startedAt", Instant.now().getEpochSecond() - SWIFT_EPOCH);
        var aps = aps("start", state);
        aps.put("input-push-channel", channel);
        aps.put("attributes-type", ATTRIBUTES);
        aps.put("attributes", attributes);
        aps.put("alert", Map.of("title", tr("Canlı şeker"), "body", tr("Kilit ekranındaki gösterge yenilendi.")));
        send(sendUrl + "/3/device/" + startToken, Map.of("aps", aps), headers(state, "apns-topic", app + ".push-type.liveactivity"));
    }

    /** Telefona görünür bildirim. 15 dakikada ulaşmayan uyarı hiç ulaşmaz. */
    void alert(String token, Alert alert) throws IOException, InterruptedException {
        var loud = critical && alert.critical();
        var aps = new LinkedHashMap<String, Object>();
        aps.put("alert", Map.of("title", alert.title(), "body", alert.text()));
        aps.put("sound", loud ? Map.of("critical", 1, "name", "default", "volume", 1.0) : "default");
        aps.put("interruption-level", loud ? "critical" : alert.level().apple);
        if (alert.answer()) aps.put("category", "ilgilen");
        send(sendUrl + "/3/device/" + token, alert.diary() == null ? Map.of("aps", aps) : Map.of("aps", aps, "diary", alert.diary()), Map.of("apns-push-type", "alert", "apns-priority", "10", "apns-topic", app,
                "apns-expiration", "" + Instant.now().plus(LiveReading.STALE).getEpochSecond(), "apns-collapse-id", alert.id()));
    }

    private void broadcast(String channel, LiveReading.State state, Map<String, Object> aps) throws IOException, InterruptedException {
        send(sendUrl + "/4/broadcasts/apps/" + app, Map.of("aps", aps), headers(state, "apns-channel-id", channel));
    }

    private static Map<String, Object> aps(String event, LiveReading.State state) {
        var aps = new LinkedHashMap<String, Object>();
        aps.put("timestamp", Instant.now().getEpochSecond());
        aps.put("event", event);
        aps.put("content-state", state);
        aps.put("stale-date", staleAt(state));
        return aps;
    }

    private static long staleAt(LiveReading.State state) {
        return state.time() + LiveReading.STALE.toSeconds() + 1;
    }

    /** Eskimiş değer telefona geç ulaşacaksa hiç ulaşmasın. */
    private static Map<String, String> headers(LiveReading.State state, String name, String value) {
        return Map.of("apns-push-type", "liveactivity", "apns-priority", "10", "apns-expiration", "" + staleAt(state), name, value);
    }

    private HttpResponse<String> send(String url, Object body, Map<String, String> headers) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20)).header("authorization", "bearer " + token())
                .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body)));
        headers.forEach(request::header);
        var reply = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        if (reply.statusCode() / 100 != 2) throw new Rejected(reply.statusCode(), reply.body());
        return reply;
    }

    private synchronized String token() {
        var now = Instant.now();
        if (token == null || tokenMade.plus(TOKEN_AGE).isBefore(now)) {
            var text = part(Map.of("alg", "ES256", "kid", keyId)) + "." + part(Map.of("iss", teamId, "iat", now.getEpochSecond()));
            try {
                var signature = Signature.getInstance("SHA256withECDSAinP1363Format");
                signature.initSign(key);
                signature.update(text.getBytes(StandardCharsets.US_ASCII));
                token = text + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(signature.sign());
            } catch (GeneralSecurityException e) {
                throw new IllegalStateException("Apple anahtarıyla imzalanamadı", e);
            }
            tokenMade = now;
        }
        return token;
    }

    private String part(Map<String, ?> value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.writeValueAsBytes(value));
    }
}
