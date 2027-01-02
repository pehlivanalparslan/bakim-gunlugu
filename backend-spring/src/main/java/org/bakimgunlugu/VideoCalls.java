package org.bakimgunlugu;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Görüntülü görüşme sunucusuna giriş belgesi. Kendi sunucumuzdaki LiveKit ile LiveKit Cloud aynı belgeyi kabul eder
 * (https://docs.livekit.io/frontends/reference/tokens-grants/). Ayarlanmadıysa görüşme bağlantısız, örnek ekranla açılır. Görüşme kaydedilmez.
 */
@Component
class VideoCalls {
    /** url: tarayıcının bağlanacağı adres. ticket: yalnız bu odaya, kısa süre içinde girmek için. */
    record Ticket(String url, String ticket) {}

    /** Yalnız odaya girerken gerekir. */
    private static final int TICKET_SECONDS = 120;
    private static final int EMPTY_ROOM_SECONDS = 120;
    /** Uzman, diyabeti olan kişi ve iki yakını. */
    private static final int PEOPLE = 4;

    private final String url;
    private final String key;
    private final String secret;
    private final JsonMapper json;

    VideoCalls(@Value("${appointments.video-url}") String url, @Value("${appointments.video-key}") String key, @Value("${appointments.video-secret}") String secret, JsonMapper json) {
        var given = (url.isBlank() ? 0 : 1) + (key.isBlank() ? 0 : 1) + (secret.isBlank() ? 0 : 1);
        if (given != 0 && given != 3) throw new IllegalStateException("Görüntülü görüşme için appointments.video-url, video-key ve video-secret birlikte verilir");
        if (given == 3 && !url.startsWith("wss://") && !url.matches("ws://(127\\.0\\.0\\.1|localhost)(:\\d+)?/?")) throw new IllegalStateException("appointments.video-url wss:// ile başlamalı");
        this.url = url;
        this.key = key;
        this.secret = secret;
        this.json = json;
    }

    boolean ready() {
        return !url.isBlank();
    }

    /** room tahmin edilemez olmalıdır; kişinin veya uzmanın adı yazılmaz. */
    Ticket ticket(String room, String identity, String name) {
        // Örnek kipin saati sabittir; belgenin süresini gerçek saat belirler.
        var now = Instant.now().getEpochSecond();
        return new Ticket(url, sign(Map.of("iss", key, "sub", identity, "name", name, "nbf", now - 10, "exp", now + TICKET_SECONDS,
                "video", Map.of("room", room, "roomJoin", true, "canSubscribe", true, "canPublish", true, "canPublishSources", new String[] {"camera", "microphone"}, "canPublishData", false),
                "roomConfig", Map.of("maxParticipants", PEOPLE, "emptyTimeout", EMPTY_ROOM_SECONDS))));
    }

    private String sign(Map<String, Object> claims) {
        var text = encode("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8)) + "." + encode(json.writeValueAsBytes(claims));
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return text + "." + encode(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String encode(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
