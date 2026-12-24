package org.bakimgunlugu.community;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** LiveKit'in oda arayüzü (https://docs.livekit.io/reference/server/server-apis/). Kayıt ve görüntü özelliği kullanılmaz. */
@Component
class LiveKit implements MeetingServer {
    /** Yalnız odaya girerken gerekir; kısa olması, çıkarılan kişinin eski belgeyle dönmesini önler. */
    private static final Duration TICKET = Duration.ofSeconds(60);
    private static final int EMPTY_ROOM_SECONDS = 120;

    private final String browserUrl;
    private final String key;
    private final String secret;
    private final JsonMapper json;
    private final Clock clock;
    private final RestClient http;

    LiveKit(@Value("${meetings.browser-url}") String browserUrl, @Value("${meetings.server-url}") String serverUrl, @Value("${meetings.key}") String key,
            @Value("${meetings.secret}") String secret, JsonMapper json, Clock clock) {
        this.browserUrl = browserUrl;
        this.key = key;
        this.secret = secret;
        this.json = json;
        this.clock = clock;
        var requests = new JdkClientHttpRequestFactory();
        requests.setReadTimeout(Duration.ofSeconds(5));
        http = RestClient.builder().requestFactory(requests).baseUrl(serverUrl + "/twirp/livekit.RoomService/").build();
    }

    @Override
    public boolean ready() {
        return !browserUrl.isBlank() && !key.isBlank() && !secret.isBlank();
    }

    @Override
    public String browserUrl() {
        return browserUrl;
    }

    @Override
    public void create(String meeting, int people) {
        call("CreateRoom", Map.of("name", meeting, "max_participants", people, "empty_timeout", EMPTY_ROOM_SECONDS), Map.of("roomCreate", true));
    }

    @Override
    public String ticket(String meeting, Member member) {
        return sign(member.id(), Map.of("name", member.name(), "metadata", member.moderator() ? "moderator" : "",
                "video", Map.of("room", meeting, "roomJoin", true, "canSubscribe", true, "canPublish", true, "canPublishSources", List.of("microphone"), "canPublishData", false)));
    }

    @Override
    public List<String> people(String meeting) {
        return call("ListParticipants", Map.of("room", meeting), admin(meeting)).path("participants").valueStream().map(p -> p.path("identity").asString()).toList();
    }

    @Override
    public void remove(String meeting, String member) {
        attempt(() -> call("RemoveParticipant", Map.of("room", meeting, "identity", member), admin(meeting)));
    }

    @Override
    public void delete(String meeting) {
        attempt(() -> call("DeleteRoom", Map.of("room", meeting), Map.of("roomCreate", true)));
    }

    private static Map<String, Object> admin(String meeting) {
        return Map.of("roomAdmin", true, "room", meeting);
    }

    /** Kişi veya oda zaten yoksa istenen sonuç sağlanmıştır; sunucu kapalıysa düzenli denetim yeniden dener. */
    private static void attempt(Runnable call) {
        try {
            call.run();
        } catch (HttpClientErrorException.NotFound e) {
            // İstenen sonuç zaten sağlanmış.
        } catch (RestClientException e) {
            LoggerFactory.getLogger(LiveKit.class).warn("Toplantı sunucusu isteği tamamlanmadı: {}", e.getClass().getSimpleName());
        }
    }

    private JsonNode call(String method, Map<String, Object> body, Map<String, Object> grant) {
        return http.post().uri(method).contentType(MediaType.APPLICATION_JSON).header("Authorization", "Bearer " + sign("topluluk", Map.of("video", grant)))
                .body(json.writeValueAsBytes(body)).retrieve().body(JsonNode.class);
    }

    private String sign(String subject, Map<String, Object> claims) {
        var now = clock.instant().getEpochSecond();
        var payload = new HashMap<>(claims);
        payload.putAll(Map.of("iss", key, "sub", subject, "nbf", now - 10, "exp", now + TICKET.toSeconds()));
        var text = encode("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8)) + "." + encode(json.writeValueAsBytes(payload));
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
