package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.trKey;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Seçilen kaynaktan ölçüm okur. Kurallar iPhone'daki DexcomShare, LibreLinkUp ve Nightscout istemcileriyle aynıdır.
 * Yeni kaynak için Login'e alan ve `read` içine bir seçenek eklenir.
 */
class LiveSource {
    /** Telefondaki giriş bilgisi; kaynağa göre yalnız ilgili alanlar doludur. Libre'de şifre değil oturum anahtarı gelir. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Login(String vendor, String username, String password, String region, URI server, String token, String accountId, UUID patientId, URI site) {
        /** Şifre günlüğe yazılmasın. */
        @Override
        public String toString() {
            return "Login[" + vendor + "]";
        }

        boolean valid() {
            return switch (vendor == null ? "" : vendor) {
                case "dexcom" -> filled(username) && filled(password) && region != null && DEXCOM.containsKey(region);
                case "libre" -> filled(token) && filled(accountId) && patientId != null && https(server)
                        && LIBRE_HOST.matcher(server.getHost()).matches();
                case "nightscout" -> https(site);
                default -> false;
            };
        }

        private static boolean filled(String text) {
            return text != null && !text.isBlank();
        }

        private static boolean https(URI address) {
            return address != null && "https".equalsIgnoreCase(address.getScheme()) && address.getHost() != null
                    && address.getRawUserInfo() == null && address.getRawQuery() == null && address.getRawFragment() == null;
        }
    }

    /** `needsSignIn`: hesap kilitlenmesin diye kendiliğinden yeniden denenmez. */
    static class Failure extends Exception {
        final boolean needsSignIn;

        Failure(boolean needsSignIn, String message) {
            super(message);
            this.needsSignIn = needsSignIn;
        }
    }

    private record Region(String url, String application) {}

    private static final String APPLICATION = "d89443d2-327c-4a6f-89e5-496bbb0317db";
    private static final Map<String, Region> DEXCOM = Map.of(
            "outsideUS", new Region("https://shareous1.dexcom.com/ShareWebServices/Services", APPLICATION),
            "us", new Region("https://share2.dexcom.com/ShareWebServices/Services", APPLICATION),
            "japan", new Region("https://share.dexcom.jp/ShareWebServices/Services", "d8665ade-9673-4e27-9ff6-92db4ce13d13"));
    private static final Pattern LIBRE_HOST = Pattern.compile("api(-[a-z0-9]{2,4})?\\.libreview\\.(io|ru)");
    private static final List<String> DEXCOM_TRENDS = List.of("None", "DoubleUp", "SingleUp", "FortyFiveUp", "Flat", "FortyFiveDown",
            "SingleDown", "DoubleDown", "NotComputable", "RateOutOfRange");
    private static final String NO_ACCOUNT = "00000000-0000-0000-0000-000000000000";
    private static final List<String> LIBRE_TRENDS = Arrays.asList(null, "down", "slightDown", "flat", "slightUp", "up");
    private static final DateTimeFormatter LIBRE_TIME = DateTimeFormatter.ofPattern("M/d/yyyy h:mm:ss a", Locale.US);
    private static final Pattern DEXCOM_TIME = Pattern.compile("\\((\\d+)");

    private final HttpClient http;
    private final JsonMapper json;
    private final Login login;
    /** Yalnız testlerde doludur. */
    private final String testUrl;
    private String session;

    LiveSource(HttpClient http, JsonMapper json, Login login, String testUrl) {
        this.http = http;
        this.json = json;
        this.login = login;
        this.testUrl = testUrl;
    }

    /** Son üç saatin ölçümleri, eskiden yeniye. Bozuk tek bir kayıt sessizce atlanmaz, bütün yanıt reddedilir. */
    List<LiveReading> read() throws Failure, InterruptedException {
        try {
            var readings = new ArrayList<>(switch (login.vendor()) {
                case "dexcom" -> dexcom();
                case "libre" -> libre();
                default -> nightscout();
            });
            readings.sort(Comparator.comparing(LiveReading::time));
            return readings;
        } catch (IOException e) {
            throw new Failure(false, trKey("Kaynağa ulaşılamadı"));
        } catch (JacksonException | IllegalArgumentException | java.time.DateTimeException e) {
            throw changed();
        }
    }

    private static Failure changed() {
        return new Failure(false, trKey("Kaynak beklenmeyen bir yanıt verdi"));
    }

    private static Failure badLogin() {
        return new Failure(true, trKey("Kaynak girişi kabul etmedi"));
    }

    // Dexcom Share

    private List<LiveReading> dexcom() throws Failure, IOException, InterruptedException {
        for (var attempt = 0; attempt < 2; attempt++) {
            if (session == null) {
                var account = identifier("General/AuthenticatePublisherAccount", "accountName", login.username());
                session = identifier("General/LoginPublisherAccountById", "accountId", account);
            }
            var list = post("Publisher/ReadPublisherLatestGlucoseValues?sessionId=" + session + "&minutes=180&maxCount=37", Map.of());
            // Oturumun süresi dolduysa bir kez yenilenir.
            if (list == null) {
                session = null;
                continue;
            }
            return list(list).stream().map(item -> {
                var at = DEXCOM_TIME.matcher((item.hasNonNull("WT") ? item.get("WT") : item.required("DT")).asString());
                if (!at.find()) throw new IllegalArgumentException("Dexcom zamanı");
                var trend = item.path("Trend");
                var name = trend.isInt() && trend.asInt() >= 0 && trend.asInt() < DEXCOM_TRENDS.size() ? DEXCOM_TRENDS.get(trend.asInt()) : trend.asString("");
                return new LiveReading(Instant.ofEpochMilli(Long.parseLong(at.group(1))), number(item, "Value"), LiveReading.trend(name));
            }).toList();
        }
        throw changed();
    }

    private String identifier(String path, String field, String value) throws Failure, IOException, InterruptedException {
        var region = DEXCOM.get(login.region());
        var reply = post(path, Map.of(field, value, "password", login.password(), "applicationId", region.application()));
        if (reply == null || !reply.isString()) throw changed();
        var id = UUID.fromString(reply.asString()).toString();
        if (id.equals(NO_ACCOUNT)) throw badLogin();
        return id;
    }

    /** Oturum artık geçerli değilse null. */
    private JsonNode post(String path, Map<String, String> body) throws Failure, IOException, InterruptedException {
        var url = (testUrl == null ? DEXCOM.get(login.region()).url() : testUrl) + "/" + path;
        var reply = send(HttpRequest.newBuilder(URI.create(url)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body))));
        if (reply.statusCode() == 200) return json.readTree(reply.body());
        var error = json.readTree(reply.body());
        var message = error.path("Message").asString("");
        switch (error.path("Code").asString("")) {
            case "SessionIdNotFound", "SessionNotValid" -> {
                return null;
            }
            case "AccountPasswordInvalid" -> throw badLogin();
            case "SSO_AuthenticateMaxAttemptsExceeded" -> throw new Failure(true, trKey("Kaynak girişi bir süre kapattı"));
            case "SSO_InternalError" -> throw message.contains("Cannot Authenticate by Account") ? badLogin() : changed();
            case "InvalidArgument" -> throw message.contains("accountName") || message.contains("password") ? badLogin() : changed();
            default -> throw changed();
        }
    }

    // LibreLinkUp

    private List<LiveReading> libre() throws Failure, IOException, InterruptedException {
        var url = (testUrl == null ? login.server().toString() : testUrl) + "/llu/connections/" + login.patientId() + "/graph";
        var reply = send(HttpRequest.newBuilder(URI.create(url)).header("product", "llu.ios").header("version", "4.16.0")
                .header("Cache-Control", "no-cache").header("Authorization", "Bearer " + login.token()).header("Account-Id", login.accountId()));
        if (reply.statusCode() == 401) throw new Failure(true, trKey("Kaynaktaki oturum sona erdi"));
        if (reply.statusCode() != 200) throw changed();
        var body = json.readTree(reply.body());
        if (body.path("data").path("step").has("type")) throw new Failure(true, trKey("Kaynakta onay bekliyor"));
        if (body.path("status").asInt(-1) != 0) throw changed();
        var items = new ArrayList<JsonNode>();
        body.path("data").path("graphData").forEach(items::add);
        var latest = body.path("data").required("connection").path("glucoseMeasurement");
        if (latest.isObject()) items.add(latest);
        var byTime = new TreeMap<Instant, LiveReading>();
        for (var item : items) {
            // FactoryTimestamp UTC'dir.
            var time = LocalDateTime.parse(item.required("FactoryTimestamp").asString(), LIBRE_TIME).toInstant(ZoneOffset.UTC);
            var value = number(item, "ValueInMgPerDl");
            if (value <= 0 || value > 1000) throw changed();
            // Sensör sınırının dışındaki değer, diğer kaynaklardaki gibi 39 veya 401 yazılır.
            if (item.path("isLow").asBoolean(false) && value <= 40) value = 39;
            if (item.path("isHigh").asBoolean(false) && value >= 400) value = 401;
            var trend = item.path("TrendArrow").asInt(0);
            byTime.put(time, new LiveReading(time, value, trend > 0 && trend < LIBRE_TRENDS.size() ? LIBRE_TRENDS.get(trend) : null));
        }
        return List.copyOf(byTime.values());
    }

    // Nightscout

    private List<LiveReading> nightscout() throws Failure, IOException, InterruptedException {
        var since = Instant.now().minus(Duration.ofHours(3)).toEpochMilli();
        var base = testUrl == null ? login.site().toString().replaceAll("/+$", "") : testUrl;
        var url = base + "/api/v1/entries/sgv.json?find%5Bdate%5D%5B%24gte%5D=" + since + "&count=180"
                + (login.token() == null ? "" : "&token=" + URLEncoder.encode(login.token(), StandardCharsets.UTF_8));
        var reply = send(HttpRequest.newBuilder(URI.create(url)));
        if (reply.statusCode() == 401 || reply.statusCode() == 403) throw badLogin();
        if (reply.statusCode() != 200) throw changed();
        var byTime = new TreeMap<Instant, LiveReading>();
        for (var item : list(json.readTree(reply.body()))) {
            var time = Instant.ofEpochMilli((long) item.required("date").asDouble());
            var value = number(item, "sgv");
            // 13'ten küçük değerler ölçüm değil, sensör hata kodudur.
            if (value >= 13) byTime.putIfAbsent(time, new LiveReading(time, value, LiveReading.trend(item.path("direction").asString(null))));
        }
        return List.copyOf(byTime.values());
    }

    private static List<JsonNode> list(JsonNode node) {
        if (!node.isArray()) throw new IllegalArgumentException("Liste bekleniyordu");
        var items = new ArrayList<JsonNode>();
        node.forEach(items::add);
        return items;
    }

    private static int number(JsonNode item, String field) {
        var value = item.required(field);
        if (!value.isNumber()) throw new IllegalArgumentException(field);
        return (int) Math.round(value.asDouble());
    }

    private HttpResponse<byte[]> send(HttpRequest.Builder request) throws IOException, InterruptedException {
        return http.send(request.header("Accept", "application/json").timeout(Duration.ofSeconds(20)).build(), HttpResponse.BodyHandlers.ofByteArray());
    }
}
