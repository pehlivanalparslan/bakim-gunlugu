package org.bakimgunlugu.community;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Gerçek HTTP üzerinden, her biri ayrı oturumdaki uydurma kişilerle. Toplantı sunucusu sahtedir.
 * -Dtest.database=jdbc:postgresql://... verilirse aynı testler PostgreSQL ve veritabanındaki oturumlarla çalışır.
 */
class CommunityTest {
    private static class MovingClock extends Clock {
        private Duration ahead = Duration.ZERO;

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return Instant.now().plus(ahead);
        }
    }

    private final MovingClock clock = new MovingClock();
    private final List<String> calls = new CopyOnWriteArrayList<>();
    private volatile List<String> room = List.of();
    private volatile boolean meetingServerUp = true;
    private HttpServer meetingServer;
    private ConfigurableApplicationContext app;
    private int port;

    @BeforeEach
    void start() throws Exception {
        meetingServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        meetingServer.createContext("/", exchange -> {
            var method = exchange.getRequestURI().getPath().replaceFirst(".*/", "");
            calls.add(method + " " + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            var body = (method.equals("ListParticipants") ? "{\"participants\":[" + String.join(",", room.stream().map(p -> "{\"identity\":\"" + p + "\"}").toList()) + "]}" : "{}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(meetingServerUp ? 200 : 503, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        meetingServer.start();
        app = run("--community.youth=true");
        port = Integer.parseInt(app.getEnvironment().getProperty("local.server.port"));
    }

    private ConfigurableApplicationContext run(String... extra) {
        return new SpringApplicationBuilder(CommunityApplication.class)
                .initializers(context -> ((GenericApplicationContext) context).registerBean("testClock", Clock.class, () -> clock, d -> d.setPrimary(true)))
                .run(Stream.concat(Stream.concat(database(), Stream.of("server.port=0", "meetings.browser-url=ws://localhost:7880",
                        "meetings.server-url=http://127.0.0.1:" + meetingServer.getAddress().getPort(), "meetings.key=anahtar", "meetings.secret=deneme-sirri-deneme-sirri-deneme-sirri", "meetings.check=1h"))
                        .map(a -> "--" + a), Stream.of(extra)).toArray(String[]::new));
    }

    /** Her açılışın kendi veritabanı veya şeması vardır. */
    private static Stream<String> database() {
        var storage = "t" + UUID.randomUUID().toString().replace("-", "");
        var postgres = System.getProperty("test.database");
        if (postgres == null) return Stream.of("spring.datasource.url=jdbc:sqlite:file:" + storage + "?mode=memory&cache=shared");
        return Stream.of("spring.profiles.active=kalici", "community.samples=true", "DATABASE_URL=" + postgres + "?currentSchema=" + storage, "DATABASE_USER=postgres", "DATABASE_PASSWORD=", "spring.flyway.schemas=" + storage);
    }

    @AfterEach
    void stop() {
        app.close();
        meetingServer.stop(0);
    }

    private Browser as(String person) throws Exception {
        return new Browser(port).as(person);
    }

    private static String post(String title, String body) {
        return "{\"topic\":\"daily\",\"title\":\"" + title + "\",\"body\":\"" + body + "\"}";
    }

    private static String ask(Browser who, String title, String body) throws Exception {
        var id = UUID.randomUUID().toString();
        assertEquals(204, who.send("PUT", "questions/" + id, post(title, body)).status());
        return id;
    }

    private static boolean sees(Browser who, String question) throws Exception {
        return who.get("questions").body().valueStream().anyMatch(q -> q.path("id").asString().equals(question));
    }

    private static String report(String reason) {
        return "{\"reason\":\"" + reason + "\"}";
    }

    private static int reportPost(Browser who, String post, String reason) throws Exception {
        return who.send("PUT", "posts/" + post + "/reports/" + UUID.randomUUID(), report(reason)).status();
    }

    @Test
    void cannotBeOpenedToRealPeopleOrTheNetwork() {
        var open = assertThrows(Exception.class, () -> run("--community.open=true"));
        assertTrue(causes(open).contains("e-Devlet yaş doğrulaması"), causes(open));
        assertTrue(causes(assertThrows(Exception.class, () -> run("--server.address=0.0.0.0"))).contains("ağa açılamaz"));
    }

    private static String causes(Throwable error) {
        return error == null ? "" : error.getMessage() + " " + causes(error.getCause());
    }

    @Test
    void questionAndAnswer() throws Exception {
        assertEquals(401, new Browser(port).get("questions").status());
        var asker = as("papatya");
        var question = ask(asker, "Set değişimi", "Hangi saatte değiştiriyorsunuz?");
        // Yanıtı kaybolan istek yinelenince ikinci soru oluşmaz; başkası aynı kimlikle üzerine yazamaz.
        assertEquals(204, asker.send("PUT", "questions/" + question, post("Set değişimi", "Hangi saatte?")).status());
        assertEquals(409, as("lodos").send("PUT", "questions/" + question, post("Başka", "Başka")).status());
        assertEquals(204, as("lodos").send("PUT", "questions/" + question + "/answers/" + UUID.randomUUID(), "{\"body\":\"Akşam 4 ünite yerine sabah değiştiriyorum\"}").status());
        var seen = asker.get("questions/" + question).body();
        assertEquals(1, seen.path("answers").size());
        assertTrue(seen.path("answers").get(0).path("dose").asBoolean(), "İnsülin miktarı içeren cevap işaretlenmeli");
        assertEquals("Lodos", seen.path("answers").get(0).path("author").path("name").asString());
        assertTrue(seen.path("question").path("mine").asBoolean());
        assertEquals(400, asker.send("PUT", "questions/" + UUID.randomUUID(), "{\"topic\":\"yok\",\"title\":\"a\",\"body\":\"b\"}").status());
    }

    @Test
    void adultsAndYouthNeverMeet() throws Exception {
        var adult = as("papatya");
        var young = as("mavi");
        var fromAdult = ask(adult, "Yetişkin sorusu", "Metin");
        var fromYoung = ask(young, "Genç sorusu", "Metin");
        assertFalse(sees(young, fromAdult));
        assertFalse(sees(adult, fromYoung));
        // Alanı elle istemek de işe yaramaz.
        assertTrue(adult.get("questions?space=youth").body().valueStream().noneMatch(q -> q.path("space").asString().equals("youth")));
        assertEquals(404, adult.get("questions/" + fromYoung).status());
        assertEquals(404, adult.send("PUT", "questions/" + fromYoung + "/answers/" + UUID.randomUUID(), "{\"body\":\"Merhaba\"}").status());
        assertEquals(404, adult.send("PUT", "members/mavi/reports/" + UUID.randomUUID(), report("other")).status());
        assertEquals(403, young.get("meetings").status());
        assertTrue(as("nar").get("questions?space=youth").body().valueStream().anyMatch(q -> q.path("id").asString().equals(fromYoung)), "Denetçi iki alanı da görür");
        // 18 yaş dolunca kişi yetişkin alanına geçer, gençlerinkini bir daha görmez.
        clock.ahead = Duration.ofDays(3 * 366);
        assertFalse(sees(young, fromYoung));
        assertTrue(sees(young, fromAdult));
    }

    @Test
    void filterStopsContactSaleAndAbuse() throws Exception {
        var adult = as("papatya");
        for (var text : List.of("Beni ara 0532 123 45 67", "yaz: 5321234567", "ali@ornek.com", "www.ornek.com adresine bak", "https://ornek", "instagramda @birisi", "bana +49 170 1234567 den ulaş")) {
            assertEquals("contact", adult.send("PUT", "questions/" + UUID.randomUUID(), post("Selam", text)).code(), text);
        }
        assertEquals("sale", adult.send("PUT", "questions/" + UUID.randomUUID(), post("Satılık sensör", "Kutusu açılmadı")).code());
        assertEquals("abuse", adult.send("PUT", "questions/" + UUID.randomUUID(), post("Sana", "GERİZEKALI mısın")).code());
        assertEquals("contact", as("mavi").send("PUT", "questions/" + UUID.randomUUID(), post("Selam", "INSTAGRAM'dan yazışalım")).code());
        // Şeker değerleri ve günlük konuşma takılmamalı.
        for (var text : List.of("Değerlerim 120 130 145 160 oldu", "Saat 14.30 ile 16.45 arası 5 kez ölçtüm", "Bu tarife bayılıyorum", "2026.12.23 günü başladık")) ask(as("lodos"), "Soru", text);
    }

    @Test
    void emergencyIsShownBeforePosting() throws Exception {
        var who = as("papatya");
        var id = UUID.randomUUID().toString();
        // Acil uyarısı, yazıda başka bir engel olsa da önce gelir.
        assertEquals("urgent", who.send("PUT", "questions/" + id, post("Yardım", "Oğlum kusuyor, 0532 123 45 67")).code());
        assertEquals("urgent", who.send("PUT", "questions/" + id, post("Yardım", "Oğlum kusuyor ve keton yüksek")).code());
        assertFalse(sees(who, id));
        assertEquals(204, who.send("PUT", "questions/" + id, "{\"topic\":\"daily\",\"title\":\"Geçen yıl\",\"body\":\"Oğlum kusuyordu, siz ne yaşadınız?\",\"notUrgent\":true}").status());
        var first = as("nar").get("moderation").body().path("items").get(0);
        assertEquals(id, first.path("postId").asString());
        assertTrue(first.path("urgent").asBoolean());
    }

    @Test
    void blockingWorksBothWays() throws Exception {
        var a = as("papatya");
        var b = as("lodos");
        var fromA = ask(a, "A sorusu", "Metin");
        var fromB = ask(b, "B sorusu", "Metin");
        assertEquals(204, a.send("POST", "blocks/lodos", null).status());
        assertFalse(sees(a, fromB));
        assertFalse(sees(b, fromA));
        assertEquals(404, b.send("PUT", "questions/" + fromA + "/answers/" + UUID.randomUUID(), "{\"body\":\"Selam\"}").status());
        assertEquals("Lodos", a.get("blocks").body().get(0).path("name").asString());
        assertEquals(0, b.get("blocks").body().size(), "Engellendiği kişiye söylenmez");
        assertEquals(403, a.send("POST", "blocks/nar", null).status());
        assertEquals(204, a.send("DELETE", "blocks/lodos", null).status());
        assertTrue(sees(a, fromB));
    }

    @Test
    void reportsHideThenModeratorDecides() throws Exception {
        var author = as("papatya");
        var post = ask(author, "Tartışmalı", "Metin");
        var first = as("lodos");
        assertEquals(204, reportPost(first, post, "abuse"));
        assertFalse(sees(first, post), "Bildiren kişi artık görmez");
        assertTrue(sees(as("zeytin"), post), "Tek bildirimle herkese kapanmaz");
        assertEquals(204, reportPost(as("zeytin"), post, "abuse"));
        for (var name : List.of("Rüzgar", "Yağmur")) assertEquals(200, new Browser(port).send("POST", "members", member(name, "1990-05-05")).status());
        var fourth = new Browser(port);
        assertEquals(204, fourth.send("POST", "session", "{\"name\":\"RÜZGAR\",\"password\":\"uzun deneme sifresi\"}").status());
        fourth.get("session");
        assertEquals(204, reportPost(fourth, post, "abuse"));
        assertEquals(404, as("nar").get("questions/" + post).status());

        assertEquals(403, author.get("moderation").status());
        assertEquals(403, author.send("POST", "moderation/decisions", "{}").status());
        var moderator = as("nar");
        var item = moderator.get("moderation").body().path("items").valueStream().filter(i -> i.path("postId").asString().equals(post)).findFirst().orElseThrow();
        assertEquals(3, item.path("reports").size());
        assertFalse(item.toString().contains("Lodos"), "Bildirenin adı denetçiye de gösterilmez");
        assertEquals(400, moderator.send("POST", "moderation/decisions", "{\"postId\":\"" + post + "\",\"remove\":true,\"suspendDays\":0}").status(), "Neden zorunlu");
        assertEquals(204, moderator.send("POST", "moderation/decisions", "{\"postId\":\"" + post + "\",\"remove\":true,\"suspendDays\":7,\"reason\":\"Hakaret\"}").status());

        assertEquals("Hakaret", author.get("me/removed").body().get(0).path("reason").asString());
        assertEquals("suspended", author.send("PUT", "questions/" + UUID.randomUUID(), post("Yine", "Ben")).code());
        assertEquals(204, author.send("PUT", "posts/" + post + "/appeal", "{\"note\":\"Yanlış anlaşıldı\"}").status());
        assertEquals(404, author.send("PUT", "posts/" + post + "/appeal", "{\"note\":\"Bir daha\"}").status());
        assertEquals(204, moderator.send("POST", "moderation/decisions", "{\"postId\":\"" + post + "\",\"remove\":false,\"suspendDays\":0}").status());
        assertTrue(sees(as("lodos"), post));
        assertEquals(0, moderator.get("moderation").body().path("items").size());
        clock.ahead = Duration.ofDays(8);
        ask(author, "Askı bitti", "Metin");
    }

    @Test
    void oneReportHidesInYouthSpace() throws Exception {
        var post = ask(as("bulut"), "Genç", "Metin");
        reportPost(as("mavi"), post, "child");
        assertFalse(sees(as("bulut"), post));
    }

    @Test
    void chatNeedsAModerator() throws Exception {
        var who = as("papatya");
        var say = "{\"body\":\"Merhaba\"}";
        assertEquals("chat-closed", who.send("PUT", "chat/" + UUID.randomUUID(), say).code());
        assertEquals(403, who.send("PUT", "moderation/duty", null).status());
        var moderator = as("nar");
        moderator.send("PUT", "moderation/duty", null);
        assertEquals(204, who.send("PUT", "chat/" + UUID.randomUUID(), say).status());
        assertEquals("Merhaba", as("lodos").get("chat").body().path("messages").valueStream().toList().getLast().path("body").asString());
        assertFalse(as("mavi").get("chat").body().toString().contains("Merhaba"));
        clock.ahead = Duration.ofMinutes(2);
        moderator.get("moderation");
        clock.ahead = Duration.ofMinutes(4);
        assertTrue(who.get("chat").body().path("open").asBoolean(), "Denetçinin açık ekranı nöbeti sürdürür");
        clock.ahead = Duration.ofMinutes(10);
        assertFalse(who.get("chat").body().path("open").asBoolean());
        assertEquals("chat-closed", who.send("PUT", "chat/" + UUID.randomUUID(), say).code());
    }

    private static String member(String name, String born) {
        return "{\"name\":\"" + name + "\",\"password\":\"uzun deneme sifresi\",\"born\":\"" + born + "\",\"rules\":true,\"healthConsent\":true}";
    }

    @Test
    void joiningChecksAgeNameAndRules() throws Exception {
        var today = app.getBean(Members.class).today();
        var child = new Browser(port);
        assertEquals("too-young", child.send("POST", "members", member("Kivi", today.minusYears(15).plusDays(1).toString())).code());
        assertEquals("too-young", child.send("POST", "members", member("Kivi", "1980-01-01")).code(), "Tarihi değiştirip yeniden deneyemez");
        var young = new Browser(port);
        assertEquals(200, young.send("POST", "members", member("Kivi", today.minusYears(15).toString())).status());
        assertEquals("youth", young.get("session").body().path("me").path("space").asString());
        assertEquals("name-taken", new Browser(port).send("POST", "members", member("KİVİ", "1980-01-01")).code());
        assertEquals("name-misleading", new Browser(port).send("POST", "members", member("Doktor Can", "1980-01-01")).code());
        assertEquals("rules", new Browser(port).send("POST", "members", member("Elma", "1980-01-01").replace("\"rules\":true", "\"rules\":false")).code());
        assertEquals("health-consent", new Browser(port).send("POST", "members", member("Elma", "1980-01-01").replace("healthConsent\":true", "healthConsent\":false")).code());
        var stranger = new Browser(port);
        for (var i = 0; i < 5; i++) assertEquals(403, stranger.send("POST", "session", "{\"name\":\"Kivi\",\"password\":\"yanlis\"}").status());
        assertEquals(429, stranger.send("POST", "session", "{\"name\":\"Kivi\",\"password\":\"uzun deneme sifresi\"}").status());
        assertEquals(404, stranger.send("POST", "session/sample/" + young.get("session").body().path("me").path("id").asString(), null).status(), "Şifreli hesaba örnek girişiyle girilemez");
    }

    @Test
    void forgottenPasswordIsRenewedWithTheCode() throws Exception {
        var who = new Browser(port);
        var code = who.send("POST", "members", member("Ayva", "1985-03-03")).body().path("recoveryCode").asString();
        who.get("session");
        assertEquals(200, who.get("questions").status());
        var forgetful = new Browser(port);
        var body = "{\"name\":\"ayva\",\"code\":\"%s\",\"password\":\"yepyeni deneme sifresi\"}";
        assertEquals("wrong-login", forgetful.send("POST", "session/recovery", body.formatted("AAAA-BBBB-CCCC-DDDD-EEEE")).code());
        assertEquals("wrong-login", forgetful.send("POST", "session/recovery", body.formatted(code).replace("ayva", "papatya")).code(), "Uydurma kişinin kodu yoktur");
        var renewed = forgetful.send("POST", "session/recovery", body.formatted(code.toLowerCase().replace("-", " ")));
        assertEquals(200, renewed.status());
        assertEquals("Ayva", forgetful.get("session").body().path("me").path("name").asString());
        assertEquals(401, who.get("questions").status(), "Eski oturum düşer");
        assertFalse(who.get("session").body().has("me"));
        assertEquals("wrong-login", new Browser(port).send("POST", "session/recovery", body.formatted(code)).code(), "Kod bir kez kullanılır");
        assertEquals(403, new Browser(port).send("POST", "session", "{\"name\":\"Ayva\",\"password\":\"uzun deneme sifresi\"}").status());
        assertEquals(204, new Browser(port).send("POST", "session", "{\"name\":\"Ayva\",\"password\":\"yepyeni deneme sifresi\"}").status());
    }

    @Test
    void changedTextsNeedConsentAgain() throws Exception {
        var who = as("papatya");
        app.getBean(JdbcClient.class).sql("UPDATE member SET texts_version = 'eski' WHERE id = 'papatya'").update();
        assertTrue(who.get("session").body().path("me").path("consentNeeded").asBoolean());
        assertEquals("consent", who.send("PUT", "questions/" + UUID.randomUUID(), post("Soru", "Metin")).code());
        assertEquals(204, who.send("PUT", "me/consent", null).status());
        assertFalse(who.get("session").body().path("me").path("consentNeeded").asBoolean());
        ask(who, "Soru", "Metin");
        assertEquals(Members.TEXTS, who.get("me/data").body().path("textsVersion").asString());
    }

    @Test
    void childSafetyReportHidesAtOnceAndNobodyJudgesThemselves() throws Exception {
        var post = ask(as("papatya"), "Şüpheli", "Metin");
        reportPost(as("lodos"), post, "child");
        assertFalse(sees(as("zeytin"), post));

        var moderator = as("nar");
        var own = ask(moderator, "Denetçinin yazısı", "Metin");
        reportPost(as("lodos"), own, "abuse");
        assertEquals("own-case", moderator.send("POST", "moderation/decisions", "{\"postId\":\"" + own + "\",\"remove\":false,\"suspendDays\":0}").code());
        as("lodos").send("PUT", "members/nar/reports/" + UUID.randomUUID(), report("abuse"));
        assertEquals("own-case", moderator.send("POST", "moderation/decisions", "{\"memberId\":\"nar\",\"remove\":false,\"suspendDays\":0}").code());
        assertEquals(3, moderator.get("moderation").body().path("items").size(), "Reddedilen karar bildirimi kapatmaz");
    }

    @Test
    void moderatorsAreAppointedOnlyBySettings() throws Exception {
        var who = new Browser(port);
        who.send("POST", "members", member("Nane", "1985-03-03"));
        who.get("session");
        var id = who.get("me/data").body().path("id").asString();
        assertEquals(403, who.get("moderation").status());
        new Appointments(app.getBean(JdbcClient.class), app.getBean(Members.class), List.of(id, "yok"), clock).run(null);
        assertEquals(200, who.get("moderation").status());
        new Appointments(app.getBean(JdbcClient.class), app.getBean(Members.class), List.of(), clock).run(null);
        assertEquals(403, who.get("moderation").status());
        assertEquals(200, as("nar").get("moderation").status(), "Uydurma denetçi kalır");
    }

    @Test
    void youthSpaceIsClosedUnlessTurnedOn() throws Exception {
        app.close();
        app = run("--community.youth=false");
        port = Integer.parseInt(app.getEnvironment().getProperty("local.server.port"));
        var born = app.getBean(Members.class).today().minusYears(16).toString();
        assertEquals("adults-only", new Browser(port).send("POST", "members", member("Kivi", born)).code());
        assertEquals(404, new Browser(port).send("POST", "session/sample/mavi", null).status());
    }

    @Test
    void deletingTheAccountRemovesEverything() throws Exception {
        var who = new Browser(port);
        assertEquals(200, who.send("POST", "members", member("Erik", "1985-03-03")).status());
        who.get("session");
        var answered = ask(who, "Cevaplanan", "Gizli ayrıntı");
        var alone = ask(who, "Cevapsız", "Gizli ayrıntı");
        var reported = ask(who, "Bildirilen", "Kötü söz");
        assertEquals(204, as("lodos").send("PUT", "questions/" + answered + "/answers/" + UUID.randomUUID(), "{\"body\":\"Cevap\"}").status());
        reportPost(as("lodos"), reported, "abuse");
        assertEquals(3, who.get("me/data").body().path("posts").size());
        assertEquals("wrong-password", who.send("DELETE", "me", "{\"password\":\"yanlis\"}").code());
        assertEquals(204, who.send("DELETE", "me", "{\"password\":\"uzun deneme sifresi\"}").status());
        assertEquals(401, who.get("questions").status());
        var other = as("papatya");
        assertFalse(sees(other, alone));
        var left = other.get("questions/" + answered).body();
        assertFalse(left.path("question").has("author") || left.path("question").has("title"));
        assertEquals("", left.path("question").path("body").asString());
        assertEquals(1, left.path("answers").size(), "Başkasının cevabı kalır");
        var db = app.getBean(JdbcClient.class);
        assertEquals(0, db.sql("SELECT COUNT(*) FROM post WHERE body LIKE '%Gizli%'").query(Integer.class).single());
        assertTrue(as("nar").get("moderation").body().path("items").toString().contains("Kötü söz"), "Bildirilen yazı silinerek denetimden kaçırılamaz");
    }

    @Test
    void ownPostsCanBeDeleted() throws Exception {
        var who = as("papatya");
        var post = ask(who, "Silinecek", "Metin");
        assertEquals(404, as("lodos").send("DELETE", "posts/" + post, null).status());
        assertEquals(204, who.send("DELETE", "posts/" + post, null).status());
        assertFalse(sees(who, post));
    }

    @Test
    void meetingsAreForAdultsAndNeedAModerator() throws Exception {
        var adult = as("papatya");
        var moderator = as("nar");
        var meeting = adult.get("meetings").body().get(0).path("id").asString();
        assertEquals("not-open", adult.send("POST", "meetings/" + meeting + "/join", null).code());
        assertEquals(403, adult.send("POST", "meetings/" + meeting + "/open", null).status());
        assertEquals(204, moderator.send("POST", "meetings/" + meeting + "/open", null).status());
        assertTrue(calls.getFirst().startsWith("CreateRoom"));
        assertEquals("adults-only", as("mavi").send("POST", "meetings/" + meeting + "/join", null).code());

        assertEquals(204, adult.send("POST", "blocks/lodos", null).status());
        var ticket = adult.send("POST", "meetings/" + meeting + "/join", null).body();
        assertEquals("lodos", ticket.path("silenced").get(0).asString());
        var claims = new String(Base64.getUrlDecoder().decode(ticket.path("token").asString().split("\\.")[1]), StandardCharsets.UTF_8);
        assertTrue(claims.contains("\"canPublishSources\":[\"microphone\"]") && claims.contains("\"canPublishData\":false") && !claims.contains("roomAdmin"), claims);
        assertEquals("papatya", claims.replaceAll(".*\"sub\":\"([^\"]+)\".*", "$1"));

        assertEquals(204, moderator.send("DELETE", "meetings/" + meeting + "/people/papatya", null).status());
        assertTrue(calls.stream().anyMatch(c -> c.startsWith("RemoveParticipant") && c.contains("papatya")));
        assertEquals("removed", adult.send("POST", "meetings/" + meeting + "/join", null).code());

        // Denetçi odadayken sürer; çıkarılan kişi eski belgeyle dönerse yeniden çıkarılır.
        calls.clear();
        room = List.of("nar", "papatya", "lodos");
        clock.ahead = Duration.ofMinutes(5);
        app.getBean(Meetings.class).watch();
        assertEquals(1, calls.stream().filter(c -> c.startsWith("RemoveParticipant")).count());
        assertEquals("open", moderator.get("meetings").body().get(0).path("state").asString());
        room = List.of("lodos");
        clock.ahead = Duration.ofMinutes(6);
        app.getBean(Meetings.class).watch();
        assertEquals("open", moderator.get("meetings").body().get(0).path("state").asString(), "Kısa kopma toplantıyı bitirmez");
        clock.ahead = Duration.ofMinutes(8);
        app.getBean(Meetings.class).watch();
        assertEquals(0, moderator.get("meetings").body().size());
        assertTrue(calls.getLast().startsWith("DeleteRoom"));
    }

    @Test
    void meetingEndsWhenItsServerIsUnreachable() throws Exception {
        var moderator = as("nar");
        var meeting = moderator.get("meetings").body().get(0).path("id").asString();
        meetingServerUp = false;
        assertEquals("meeting-server-down", moderator.send("POST", "meetings/" + meeting + "/open", null).code());
        assertEquals("planned", moderator.get("meetings").body().get(0).path("state").asString());
        meetingServerUp = true;
        moderator.send("POST", "meetings/" + meeting + "/open", null);
        meetingServerUp = false;
        clock.ahead = Duration.ofMinutes(3);
        app.getBean(Meetings.class).watch();
        assertEquals(0, moderator.get("meetings").body().size());
        assertEquals("not-open", as("lodos").send("POST", "meetings/" + meeting + "/join", null).code());
    }

    @Test
    void oldChatIsDeleted() throws Exception {
        clock.ahead = Duration.ofDays(31);
        app.getBean(Cleanup.class).run();
        var left = as("papatya");
        assertEquals(0, left.get("chat").body().path("messages").size());
        assertTrue(left.get("questions").body().size() > 0);
    }
}
