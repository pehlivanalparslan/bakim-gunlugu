package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.bakimgunlugu.LivePush.Request;
import org.bakimgunlugu.LivePushStore.Saved;
import org.bakimgunlugu.LiveSource.Login;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Sahte Dexcom ve sahte Apple sunucusuyla uzaktaki iPhone'un güncellenmesi. */
class LivePushTest {
    private record Sent(String path, String type, String channel, String priority, String authorization, String collapse, JsonNode body) {
        JsonNode aps() {
            return body.path("aps");
        }
    }

    private static final Login DEXCOM = new Login("dexcom", "ornek", "gizli-sifre", "outsideUS", null, null, null, null, null);
    private static final String PHONE = "ab".repeat(40);

    @TempDir
    Path folder;

    private final JsonMapper json = JsonMapper.builder().build();
    private final BlockingQueue<Sent> apple = new LinkedBlockingQueue<>();
    private final AtomicInteger logins = new AtomicInteger();
    private volatile List<LiveReading> readings = List.of();
    private volatile boolean passwordAccepted = true;
    private KeyPair key;
    private HttpServer fake;

    @BeforeEach
    void startFakes() throws Exception {
        var generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        key = generator.generateKeyPair();
        Files.writeString(folder.resolve("apple.p8"), "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder().encodeToString(key.getPrivate().getEncoded()) + "\n-----END PRIVATE KEY-----\n");
        fake = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        fake.createContext("/General/", x -> {
            logins.incrementAndGet();
            var body = json.readTree(x.getRequestBody().readAllBytes());
            // Oturum hesabı söyler; her çocuğun kaynağı ayrı ölçüm verebilir.
            var account = body.has("accountName") ? UUID.nameUUIDFromBytes(body.get("accountName").asString().getBytes(StandardCharsets.UTF_8)).toString() : body.path("accountId").asString();
            if (passwordAccepted) reply(x, 200, json.writeValueAsString(account));
            else reply(x, 500, "{\"Code\":\"AccountPasswordInvalid\"}");
        });
        fake.createContext("/Publisher/", x -> reply(x, 200, json.writeValueAsString(readingsOf(x).reversed().stream()
                .map(r -> Map.of("WT", "Date(" + r.time().toEpochMilli() + ")", "Value", r.mgdl(), "Trend", "FortyFiveUp")).toList())));
        fake.createContext("/apple/", x -> {
            var h = x.getRequestHeaders();
            var body = json.readTree(x.getRequestBody().readAllBytes());
            apple.add(new Sent(x.getRequestURI().getPath(), h.getFirst("apns-push-type"), h.getFirst("apns-channel-id"),
                    h.getFirst("apns-priority"), h.getFirst("authorization"), h.getFirst("apns-collapse-id"), body));
            if (x.getRequestURI().getPath().endsWith("/channels")) {
                x.getResponseHeaders().add("apns-channel-id", "a2FuYWw=");
                reply(x, 201, "");
            } else {
                reply(x, 200, "");
            }
        });
        fake.start();
    }

    @AfterEach
    void stopFakes() {
        fake.stop(0);
    }

    @Test
    void sendsEachNewReadingOnce() throws Exception {
        var now = Instant.now();
        readings = List.of(new LiveReading(now.minusSeconds(660), 110, null), new LiveReading(now.minusSeconds(360), 118, null));
        try (var server = start()) {
            assertEquals("a2FuYWw=", server.getBean(LivePush.class).turnOn(new Request(DEXCOM, "Deniz Örnek", PHONE)).channel());
            assertEquals("/apple/1/apps/org.bakimgunlugu.app/channels", next().path());
            var first = next();
            assertEquals("/apple/4/broadcasts/apps/org.bakimgunlugu.app", first.path());
            assertEquals("liveactivity", first.type());
            assertEquals("a2FuYWw=", first.channel());
            assertEquals("update", first.aps().path("event").asString());
            assertEquals(118, first.aps().path("content-state").path("mgdl").asInt());
            assertEquals(now.minusSeconds(360).getEpochSecond() + 901, first.aps().path("stale-date").asLong());
            assertTrue(signedByUs(first.authorization().substring("bearer ".length())));

            // Aynı ölçüm yeniden okunur ama yeniden yollanmaz; yenisi hemen gider.
            assertNull(apple.poll(500, TimeUnit.MILLISECONDS));
            readings = List.of(readings.getLast(), new LiveReading(now, 126, null));
            var second = next();
            assertEquals(126, second.aps().path("content-state").path("mgdl").asInt());
            assertEquals(6, second.aps().path("content-state").path("dots").get(0).path("ago").asInt());
        }
        assertFalse(Files.readString(folder.resolve("kisisel.db"), StandardCharsets.ISO_8859_1).contains("gizli-sifre"));
    }

    @Test
    void startsANewActivityBeforeIosEndsTheOldOne() throws Exception {
        readings = List.of(new LiveReading(Instant.now(), 126, null));
        var eightHoursAgo = Instant.now().minusSeconds(8 * 3600).getEpochSecond();
        try (var server = start()) {
            var saved = new Saved(DEXCOM, "Deniz Örnek", PHONE, "a2FuYWw=", eightHoursAgo, "tr");
            server.getBean(JdbcClient.class).sql("INSERT INTO live_push (id, payload) VALUES (1, :p)")
                    .param("p", server.getBean(Seal.class).close("live-push", json.writeValueAsBytes(saved))).update();
        }
        // Sunucu yeniden başlayınca telefona gerek kalmadan sürer.
        try (var server = start()) {
            assertEquals("end", next().aps().path("event").asString());
            var start = next();
            assertEquals("/apple/3/device/" + PHONE, start.path());
            assertEquals("start", start.aps().path("event").asString());
            assertEquals("a2FuYWw=", start.aps().path("input-push-channel").asString());
            assertEquals("GlucoseActivityAttributes", start.aps().path("attributes-type").asString());
            assertEquals("Deniz Örnek", start.aps().path("attributes").path("person").asString());
            assertTrue(start.aps().path("alert").has("title"));
            assertTrue(server.getBean(LivePush.class).status().on());
        }
        // Yeni başlangıç saklandı; yeniden başlatınca ikinci bir etkinlik açılmaz.
        try (var server = start()) {
            assertEquals("update", next().aps().path("event").asString());
        }
    }

    /** Bulutta olduğu gibi: telefonun konuştuğu süreç ile güncelleyen süreç ayrıdır. */
    @Test
    void workerRunsInItsOwnProcess() throws Exception {
        readings = List.of(new LiveReading(Instant.now(), 126, null));
        try (var api = start("--push.worker=false")) {
            var push = api.getBean(LivePush.class);
            push.turnOn(new Request(DEXCOM, null, null));
            next();
            assertNull(apple.poll(500, TimeUnit.MILLISECONDS), "API süreci kaynağı okumamalı");
            try (var worker = start()) {
                assertEquals("update", next().aps().path("event").asString());
                push.turnOff();
                Thread.sleep(400);
                readings = List.of(new LiveReading(Instant.now(), 131, null));
                assertNull(apple.poll(500, TimeUnit.MILLISECONDS), "Kapatılınca durmalı");
                passwordAccepted = false;
                push.turnOn(new Request(DEXCOM, null, null));
                next();
                for (var i = 0; i < 50 && push.status().problem() == null; i++) Thread.sleep(100);
                assertEquals("Kaynak girişi kabul etmedi", push.status().problem());
            }
        }
    }

    @Test
    void stopsWhenTheSourceRejectsTheLogin() throws Exception {
        passwordAccepted = false;
        try (var server = start()) {
            var push = server.getBean(LivePush.class);
            push.turnOn(new Request(DEXCOM, null, null));
            next();
            for (var i = 0; i < 50 && push.status().problem() == null; i++) Thread.sleep(100);
            assertEquals("Kaynak girişi kabul etmedi", push.status().problem());
            Thread.sleep(500);
            assertEquals(1, logins.get());
            push.turnOff();
            assertFalse(push.status().on());
            assertTrue(apple.isEmpty());
        }
    }

    @Test
    void doesNotSendStaleReadings() throws Exception {
        readings = List.of(new LiveReading(Instant.now().minusSeconds(1200), 126, null));
        try (var server = start()) {
            server.getBean(LivePush.class).turnOn(new Request(DEXCOM, null, PHONE));
            next();
            assertNull(apple.poll(1, TimeUnit.SECONDS));
        }
    }

    /** Şeker uyarısı ve haber, telefonun uyanmasını beklemeden gelir. */
    @Test
    void sendsAlertsAndNewsToPhones() throws Exception {
        var now = Instant.now();
        readings = List.of(new LiveReading(now.minusSeconds(660), 64, null), new LiveReading(now.minusSeconds(360), 61, null));
        var limits = json.readValue("{\"own\":{\"day\":{\"low\":70,\"high\":0,\"highMinutes\":60,\"fast\":0}},\"timed\":{}}", GlucoseAlert.Profiles.class);
        var mother = Person.owner("Anne");
        try (var server = start()) {
            var phones = server.getBean(PhoneAlerts.class);
            phones.save(mother, new PhoneAlerts.Input("cd".repeat(32), "Europe/Istanbul", true, null, limits));
            // Erişimi olmayan kişinin telefonuna değer gitmez.
            phones.save(new Person("silinen", "Teyze", Role.CARER, java.util.Set.of(Permission.GLUCOSE), null), new PhoneAlerts.Input("ef".repeat(32), "Europe/Istanbul", true, null, limits));
            server.getBean(LivePush.class).turnOn(new Request(DEXCOM, null, null));
            next();
            var alert = next();
            assertEquals("/apple/3/device/" + "cd".repeat(32), alert.path());
            assertEquals("alert", alert.type());
            assertEquals("Şeker düşük: 61 mg/dL", alert.aps().at("/alert/title").asString());
            assertEquals("time-sensitive", alert.aps().path("interruption-level").asString());
            assertEquals("ilgilen", alert.aps().path("category").asString());
            assertEquals("update", next().aps().path("event").asString());
            // Durum sürerken her ölçümde yeniden çalmaz; ayar yeniden gönderilse de susma süresi korunur.
            phones.save(mother, new PhoneAlerts.Input("cd".repeat(32), "Europe/Istanbul", true, null, limits));
            readings = List.of(readings.getLast(), new LiveReading(Instant.now(), 60, null));
            assertEquals("liveactivity", next().type());

            phones.news(mother, Attention.Kind.HELP);
            assertNull(apple.poll(500, TimeUnit.MILLISECONDS), "Haberi veren kişinin kendisine gitmemeli");
            phones.news(new Person("teyze", "Teyze", Role.CARER, java.util.Set.of(), null), Attention.Kind.HELP);
            assertEquals("Teyze bakmanızı istiyor", next().aps().at("/alert/title").asString());

            phones.save(mother, new PhoneAlerts.Input("cd".repeat(32), "Europe/Istanbul", false, null, null));
            phones.news(new Person("teyze", "Teyze", Role.CARER, java.util.Set.of(), null), Attention.Kind.HELP);
            assertNull(apple.poll(500, TimeUnit.MILLISECONDS), "Kapatılan telefona gitmemeli");

            // Aile akışı: ayrı adda, sessiz, içeriksiz; haber izni kapalıyken de ayrıca açılabilir.
            var writer = new Person("teyze", "Teyze", Role.CARER, java.util.Set.of(Permission.FEED), null);
            phones.save(mother, new PhoneAlerts.Input("cd".repeat(32), "Europe/Istanbul", false, true, null));
            server.getBean(FamilyFeed.class).write(writer, UUID.randomUUID(), new FamilyFeedModel.MessageInput("3 ünite yaptım", null));
            var message = next().aps();
            assertEquals("Teyze aile akışına yazdı", message.at("/alert/title").asString());
            assertEquals("active", message.path("interruption-level").asString());
            assertFalse(message.toString().contains("3 ünite"));
            server.getBean(FamilyFeed.class).choose(mother, new FamilyFeedStore.Choice(false, false, true));
            server.getBean(FamilyFeed.class).write(writer, UUID.randomUUID(), new FamilyFeedModel.MessageInput("Uyudu", null));
            assertNull(apple.poll(500, TimeUnit.MILLISECONDS), "İstemediği bildirim gitmemeli");
        }
    }

    @Test
    void acceptsOnlyCompleteLoginsToKnownAddresses() {
        var id = UUID.randomUUID();
        assertTrue(new Login("nightscout", null, null, null, null, null, null, null, URI.create("https://ornek.example/alt")).valid());
        assertFalse(new Login("nightscout", null, null, null, null, null, null, null, URI.create("http://ornek.example")).valid());
        assertTrue(new Login("libre", null, null, null, URI.create("https://api-eu.libreview.io"), "a", "b", id, null).valid());
        assertFalse(new Login("libre", null, null, null, URI.create("https://libreview.io.example"), "a", "b", id, null).valid());
        assertFalse(new Login("dexcom", "a", "b", "mars", null, null, null, null, null).valid());
        assertFalse(new Login("baska", "a", "b", "us", null, null, null, null, null).valid());
        assertFalse(DEXCOM.toString().contains("gizli-sifre"));
    }

    @Test
    void readsLibreAndNightscout() throws Exception {
        var minute = Instant.ofEpochSecond(1_798_020_300);
        fake.createContext("/llu/", x -> reply(x, 200, """
                {"status":0,"data":{"connection":{"glucoseMeasurement":{"FactoryTimestamp":"12/23/2026 10:05:00 AM","ValueInMgPerDl":400,"isHigh":true,"TrendArrow":4}},
                "graphData":[{"FactoryTimestamp":"12/23/2026 10:00:00 AM","ValueInMgPerDl":180}]}}"""));
        fake.createContext("/api/v1/entries/", x -> reply(x, 200, """
                [{"sgv":126,"date":1798020300000,"direction":"Flat"},{"sgv":126,"date":1798020300000,"direction":"Flat"},{"sgv":5,"date":1798020000000}]"""));
        var url = "http://127.0.0.1:" + fake.getAddress().getPort();
        try (var http = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()) {
            var libre = new Login("libre", null, null, null, URI.create("https://api-eu.libreview.io"), "a", "b", UUID.randomUUID(), null);
            assertEquals(List.of(new LiveReading(minute.minusSeconds(300), 180, null), new LiveReading(minute, 401, "slightUp")),
                    new LiveSource(http, json, libre, url).read());
            var nightscout = new Login("nightscout", null, null, null, null, "a", null, null, URI.create("https://ornek.example"));
            assertEquals(List.of(new LiveReading(minute, 126, "flat")), new LiveSource(http, json, nightscout, url).read());
        }
    }

    @Test
    void stateMatchesTheContract() throws Exception {
        var contract = json.readTree(Files.readString(Path.of("../contract/live-state.json")));
        var input = new ArrayList<LiveReading>();
        contract.path("readings").forEach(r -> input.add(new LiveReading(Instant.ofEpochSecond(r.path("at").asLong()), r.path("mgdl").asInt(),
                LiveReading.trend(r.path("trend").asString(null)))));
        assertEquals(contract.path("state").toString(), json.valueToTree(LiveReading.State.of(input)).toString());
    }

    @Test
    void isOffWithoutAppleKey() {
        try (var server = run(new String[0])) {
            var push = server.getBean(LivePush.class);
            assertFalse(push.status().ready());
            assertThrows(ResponseStatusException.class, () -> push.turnOn(new Request(DEXCOM, null, null)));
        }
    }

    /** İstek yokken işlemcisi duran ortam: görev yalnız dışarıdan, doğru kodla uyandırılınca çalışır. */
    @Test
    void worksOnlyWhenWokenFromOutside() throws Exception {
        readings = List.of(new LiveReading(Instant.now(), 126, null));
        var code = "k".repeat(32);
        try (var server = start("--push.tick-code=" + code)) {
            server.getBean(LivePush.class).turnOn(new Request(DEXCOM, null, null));
            next();
            assertNull(apple.poll(500, TimeUnit.MILLISECONDS), "Kendiliğinden çalışmamalı");
            assertEquals(403, wake(server, "yanlis"));
            assertNull(apple.poll(300, TimeUnit.MILLISECONDS));
            assertEquals(204, wake(server, code));
            assertEquals("update", next().aps().path("event").asString());
            assertEquals(204, wake(server, code));
            assertNull(apple.poll(300, TimeUnit.MILLISECONDS), "Aynı ölçüm yinelenmemeli");
        }
        assertThrows(Exception.class, () -> start("--push.tick-code=kisa"));
    }

    private static int wake(ConfigurableApplicationContext server, String code) throws Exception {
        var url = "http://127.0.0.1:" + server.getEnvironment().getProperty("local.server.port") + PushTick.PATH;
        try (var client = java.net.http.HttpClient.newBuilder().proxy(java.net.http.HttpClient.Builder.NO_PROXY).build()) {
            var request = java.net.http.HttpRequest.newBuilder(java.net.URI.create(url)).header("Push-Tick-Code", code).POST(java.net.http.HttpRequest.BodyPublishers.noBody()).build();
            return client.send(request, java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode();
        }
    }

    private final Map<String, List<LiveReading>> perAccount = new ConcurrentHashMap<>();

    private List<LiveReading> readingsOf(HttpExchange x) {
        return perAccount.entrySet().stream().filter(e -> x.getRequestURI().getQuery().contains(UUID.nameUUIDFromBytes(e.getKey().getBytes(StandardCharsets.UTF_8)).toString()))
                .map(Map.Entry::getValue).findFirst().orElse(readings);
    }

    /** Aynı telefonda iki çocuğun günlüğü: her uyarı kimin olduğunu söyler ve biri ötekinin yerine geçmez. */
    @Test
    void keepsEachDiaryApart() throws Exception {
        var now = Instant.now();
        perAccount.put("ece", List.of(new LiveReading(now.minusSeconds(660), 64, null), new LiveReading(now.minusSeconds(360), 61, null)));
        perAccount.put("can", List.of(new LiveReading(now.minusSeconds(660), 150, null), new LiveReading(now.minusSeconds(360), 151, null)));
        var url = "http://127.0.0.1:" + fake.getAddress().getPort();
        try (var server = new PersonalServer(folder, "--diary.many=true", "--push.apple-key-file=" + folder.resolve("apple.p8"), "--push.apple-key-id=ANAHTAR123", "--push.apple-team-id=TAKIM12345",
                "--push.apple-send-url=" + url + "/apple", "--push.apple-channel-url=" + url + "/apple", "--push.source-url=" + url, "--push.retry=100ms", "--push.poll=100ms")) {
            var parent = PeopleTest.Rules.signUp(server, PersonalServer.CODE, "anne", "Anne");
            var ids = new ArrayList<String>();
            for (var child : List.of("Ece", "Can", "Kaynaksız")) ids.add(parent.ok("POST", "account/diaries", "{\"name\":\"" + child + "\"}").json().get("id").asString());
            var alerts = "{\"token\":\"" + "cd".repeat(32) + "\",\"zone\":\"Europe/Istanbul\",\"news\":true,\"profiles\":{\"own\":{\"day\":{\"low\":70,\"high\":140,\"highMinutes\":0,\"fast\":0}},\"timed\":{}}}";
            for (var i = 0; i < 2; i++) {
                parent.diary = ids.get(i);
                parent.ok("PUT", "phone-alerts", alerts);
                parent.ok("PUT", "live-push", "{\"login\":{\"vendor\":\"dexcom\",\"username\":\"" + List.of("ece", "can").get(i) + "\",\"password\":\"gizli-sifre\",\"region\":\"outsideUS\"}}");
            }
            var sent = new ArrayList<Sent>();
            for (var i = 0; i < 6; i++) sent.add(next());
            assertNull(apple.poll(500, TimeUnit.MILLISECONDS), "Kaynağı olmayan günlük bir şey yollamamalı");
            var shown = sent.stream().filter(m -> "alert".equals(m.type())).collect(Collectors.toMap(m -> m.body().get("diary").asString(), m -> m.aps().at("/alert/title").asString()));
            assertEquals(Map.of(ids.get(0), "Ece: Şeker düşük: 61 mg/dL", ids.get(1), "Can: Şeker yüksek: 151 mg/dL"), shown);
            assertEquals(2, sent.stream().filter(m -> "alert".equals(m.type())).map(Sent::collapse).distinct().count());
            // Birinin kaynağı girişi reddederse öteki sürer.
            parent.diary = ids.get(0);
            parent.ok("DELETE", "live-push", null);
            perAccount.put("can", List.of(perAccount.get("can").getLast(), new LiveReading(now, 139, null)));
            assertEquals(139, next().aps().path("content-state").path("mgdl").asInt());
            assertFalse(parent.get("live-push").get("on").asBoolean());
            // Silinen günlüğün kaynağı artık okunmaz.
            server.context.getBean(Diaries.class).delete(ids.get(1));
            Thread.sleep(300);
            perAccount.put("can", List.of(new LiveReading(now.plusSeconds(1), 145, null)));
            assertNull(apple.poll(500, TimeUnit.MILLISECONDS));
        }
    }

    private Sent next() throws InterruptedException {
        var sent = apple.poll(10, TimeUnit.SECONDS);
        assertTrue(sent != null, "Apple'a beklenen istek gelmedi");
        return sent;
    }

    private boolean signedByUs(String token) throws Exception {
        var parts = token.split("\\.");
        assertEquals("ANAHTAR123", json.readTree(Base64.getUrlDecoder().decode(parts[0])).path("kid").asString());
        assertEquals("TAKIM12345", json.readTree(Base64.getUrlDecoder().decode(parts[1])).path("iss").asString());
        var check = Signature.getInstance("SHA256withECDSAinP1363Format");
        check.initVerify(key.getPublic());
        check.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
        return check.verify(Base64.getUrlDecoder().decode(parts[2]));
    }

    private ConfigurableApplicationContext start(String... extra) {
        var url = "http://127.0.0.1:" + fake.getAddress().getPort();
        var args = new ArrayList<>(List.of("--push.apple-key-file=" + folder.resolve("apple.p8"), "--push.apple-key-id=ANAHTAR123", "--push.apple-team-id=TAKIM12345",
                "--push.apple-send-url=" + url + "/apple", "--push.apple-channel-url=" + url + "/apple", "--push.source-url=" + url, "--push.retry=100ms", "--push.poll=100ms"));
        args.addAll(List.of(extra));
        return run(args.toArray(String[]::new));
    }

    private ConfigurableApplicationContext run(String... extra) {
        var args = new ArrayList<>(List.of("--server.port=0", "--spring.profiles.active=kisisel", "--separate-doses.file=" + folder.resolve("onay.json"),
                "--diary.database=" + folder.resolve("kisisel.db"), "--diary.key-file=" + folder.resolve("anahtar/gunluk.key")));
        args.addAll(List.of(extra));
        return new SpringApplicationBuilder(Application.class).run(args.toArray(String[]::new));
    }

    private static void reply(HttpExchange x, int status, String body) throws IOException {
        x.getRequestBody().readAllBytes();
        var bytes = body.getBytes(StandardCharsets.UTF_8);
        x.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        x.getResponseBody().write(bytes);
        x.close();
    }
}
