package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.bakimgunlugu.PersonalServer.Phone;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/** Aile akışı: kayıtlar yerinden okunur, izinler akışta ve bildirimde geçerlidir, mesaj kayıt oluşturmaz. Veriler uydurmadır. */
class FamilyFeedTest {
    @TempDir
    Path folder;

    private PersonalServer server;
    private Phone owner, father, aunt;
    private final UUID auntId = UUID.randomUUID();

    @BeforeEach
    void start() {
        server = new PersonalServer(folder);
        owner = server.owner();
        owner.ok("PUT", "members/owner", "{\"name\":\"Anne\"}");
        father = MembersTest.add(server, owner, UUID.randomUUID(), MembersTest.member("Baba", "parent", Duration.ofDays(300), "glucose", "insulin", "meals", "history", "tasks", "write", "feed"));
        // İnsülini, geçmişi ve görevleri görmez.
        aunt = MembersTest.add(server, owner, auntId, MembersTest.member("Teyze", "carer", Duration.ofDays(2), "glucose", "meals", "feed"));
    }

    @AfterEach
    void stop() {
        server.close();
    }

    /** Gece yarısından hemen sonra çalışan sınamada da bugünde kalan an. */
    private static String today(int minutesAgo) {
        var midnight = Instant.now().atOffset(CareRules.TURKEY).toLocalDate().atStartOfDay().toInstant(CareRules.TURKEY);
        var at = Instant.now().minus(minutesAgo, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS);
        return CareRules.iso(at.isBefore(midnight) ? midnight : at);
    }

    private static UUID entry(Phone phone, String at, String rest) {
        var id = UUID.randomUUID();
        phone.ok("PUT", "entries/" + id, "{\"effectiveAt\":\"" + at + "\"," + rest + "}");
        return id;
    }

    private static UUID write(Phone phone, String text, String topic, String day) {
        var id = UUID.randomUUID();
        phone.ok("PUT", "feed/messages/" + id, "{\"text\":\"" + text + "\"" + (topic == null ? "" : ",\"replyTo\":{\"id\":\"" + topic + "\",\"day\":\"" + day + "\"}") + "}");
        return id;
    }

    private static JsonNode item(JsonNode feed, String id) {
        return feed.get("items").valueStream().filter(i -> i.get("id").asString().equals(id)).findFirst().orElse(null);
    }

    private static List<String> kinds(JsonNode feed) {
        return feed.get("items").valueStream().map(i -> i.get("kind").asString()).distinct().sorted().toList();
    }

    @Test
    void showsRecordsInOrderAndHidesWhatIsNotShared() {
        var meal = entry(father, today(5), "\"type\":\"meal\",\"mealName\":\"Mercimek\",\"carbsG\":32.5");
        var dose = entry(father, today(4), "\"type\":\"insulin\",\"units\":2.5");
        owner.ok("PUT", "glucose", "{\"source\":\"Dexcom\",\"readings\":[{\"at\":\"" + today(3) + "\",\"mgDl\":64}]}");
        owner.ok("PUT", "attention", "{\"kind\":\"handling\"}");
        owner.ok("PUT", "tasks/" + UUID.randomUUID(), "{\"kind\":\"other\",\"title\":\"Set değişimi\",\"audience\":[]}");
        write(owner, "Okuldan alındı", null, null);

        var feed = owner.get("feed");
        assertEquals(List.of("attention", "glucose", "insulin", "meal", "message", "task"), kinds(feed));
        var times = feed.get("items").valueStream().map(i -> CareRules.instant(i.get("at").asString())).toList();
        assertEquals(times.stream().sorted().toList(), times);
        assertEquals("Mercimek", item(feed, "event:" + meal).get("title").asString());
        assertEquals("32,5 g karbonhidrat", item(feed, "event:" + meal).get("detail").asString());
        assertEquals("Baba", item(feed, "event:" + meal).get("by").asString());
        assertEquals("Bolus: 2,5 ünite", item(feed, "event:" + dose).get("title").asString());
        assertEquals("low", feed.get("items").valueStream().filter(i -> i.get("kind").asString().equals("glucose")).findFirst().orElseThrow().get("tone").asString());
        assertEquals(64, feed.at("/live/mgDl").asInt());
        assertFalse(feed.at("/live/stale").asBoolean());
        assertEquals(List.of("Anne", "Baba", "Teyze"), feed.get("readers").valueStream().map(JsonNode::asString).toList());

        // Teyze insülini ve görevleri hiçbir biçimde görmez.
        var hers = aunt.get("feed");
        assertEquals(List.of("attention", "glucose", "meal", "message"), kinds(hers));
        assertEquals(List.of("insulin", "tasks"), hers.get("hidden").valueStream().map(JsonNode::asString).toList());
        assertFalse(hers.toString().contains("2,5 ünite"));
        assertEquals(403, aunt.status("GET", "feed?day=2026-01-01"));
        assertEquals(200, father.status("GET", "feed?day=2026-01-01"));
        assertEquals(400, father.status("GET", "feed?day=dun"));
        // Günlük yanıtına ekleyen kişi ve ulaşma anı sızmaz.
        assertFalse(owner.get("days/today").toString().contains("addedBy"));
    }

    @Test
    void repliesFollowTheirTopic() {
        var dose = entry(father, today(2), "\"type\":\"insulin\",\"units\":3");
        var day = owner.get("feed").get("day").asString();
        var reply = write(owner, "3 ünite fazla değil mi?", "event:" + dose, day);
        var nested = write(father, "Öğün büyüktü", "message:" + reply, day);

        var feed = father.get("feed");
        var shown = item(feed, "message:" + reply);
        assertEquals("Bolus: 3 ünite", shown.at("/reply/title").asString());
        assertTrue(shown.get("doseLike").asBoolean());
        assertEquals("Anne: 3 ünite fazla değil mi?", item(feed, "message:" + nested).at("/reply/title").asString());
        // Doza ve doza verilen yanıta yazılanı, dozu görmeyen kişi görmez; konuya da yazamaz.
        assertEquals(List.of(), kinds(aunt.get("feed")));
        assertEquals(404, aunt.send("PUT", "feed/messages/" + UUID.randomUUID(), "{\"text\":\"x\",\"replyTo\":{\"id\":\"event:" + dose + "\",\"day\":\"" + day + "\"}}").status());
        assertEquals(0, aunt.get("feed/news?after=" + CareRules.iso(Instant.now().minusSeconds(600)).replace("+", "%2B")).get("news").size());

        // Mesaj ne dozu ne toplamı değiştirir; kayıt silinince yanıt kalır, içeriği kalmaz.
        assertEquals(3.0, owner.get("days/today").at("/summary/total").asDouble());
        father.ok("DELETE", "entries/" + dose, null);
        assertEquals("Silinmiş kayıt", item(father.get("feed"), "message:" + reply).at("/reply/title").asString());
        assertEquals(List.of(), kinds(aunt.get("feed")), "Konusu silinen yanıt da gizli kalır");
    }

    @Test
    void messagesAreWrittenOnceAndRemovedByTheirWriter() {
        var id = UUID.randomUUID();
        for (var i = 0; i < 2; i++) aunt.ok("PUT", "feed/messages/" + id, "{\"text\":\"  Parka çıktık  \"}");
        assertEquals(409, aunt.send("PUT", "feed/messages/" + id, "{\"text\":\"Başka\"}").status());
        assertEquals(409, father.send("PUT", "feed/messages/" + id, "{\"text\":\"Parka çıktık\"}").status());
        assertEquals(400, aunt.send("PUT", "feed/messages/" + UUID.randomUUID(), "{\"text\":\" \"}").status());
        assertEquals(400, aunt.send("PUT", "feed/messages/" + UUID.randomUUID(), "{\"text\":\"" + "a".repeat(1001) + "\"}").status());
        var feed = father.get("feed");
        assertEquals(1, feed.get("items").size());
        assertEquals("Parka çıktık", feed.at("/items/0/title").asString());
        assertFalse(feed.at("/items/0").has("deletable"));
        assertTrue(aunt.get("feed").at("/items/0/deletable").asBoolean());
        assertEquals(403, father.status("DELETE", "feed/messages/" + id));
        aunt.ok("DELETE", "feed/messages/" + id, null);
        assertEquals(0, father.get("feed").get("items").size());

        // Saklanan satırda mesaj da gün de okunmaz.
        write(aunt, "Gizli cümle", null, null);
        var db = server.context.getBean(JdbcClient.class);
        var row = db.sql("SELECT day, payload FROM sealed_feed").query((r, n) -> r.getString("day") + new String(r.getBytes("payload"), java.nio.charset.StandardCharsets.ISO_8859_1)).single();
        assertFalse(row.contains("Gizli") || row.contains(father.get("feed").get("day").asString()));

        // Erişimi biten kişi ilk isteğinde kesilir; yazdığı kalır.
        owner.ok("DELETE", "members/" + auntId, null);
        assertEquals(401, aunt.status("GET", "feed"));
        assertEquals("Teyze", father.get("feed").at("/items/0/by").asString());
        assertEquals(List.of("Anne", "Baba"), father.get("feed").get("readers").valueStream().map(JsonNode::asString).toList());
    }

    /** İzni olmayan eski üye akışa kendiliğinden girmez. */
    @Test
    void needsItsOwnPermission() {
        var school = MembersTest.add(server, owner, UUID.randomUUID(), MembersTest.member("Öğretmen", "school", Duration.ofDays(30), "card", "tasks", "glucose"));
        for (var path : List.of("GET feed", "GET feed/news", "GET feed/choice", "PUT feed/choice", "PUT feed/messages/" + auntId, "DELETE feed/messages/" + auntId,
                "GET entries/" + auntId + "/photos", "GET entries/" + auntId + "/photos/" + auntId, "DELETE entries/" + auntId + "/photos/" + auntId)) {
            var parts = path.split(" ");
            assertEquals(403, school.status(parts[0], parts[1]), path);
        }
        assertFalse(owner.get("feed").get("readers").toString().contains("Öğretmen"));
    }

    /** Glooko gibi geç yazan kaynağın dozu, verildiği saatte ve geç geldiği yazılarak görünür; yeniden okunması onu geciktirmez. */
    @Test
    void latePumpDoseSaysWhenItArrived() {
        var given = Instant.now().minus(50, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS);
        pump(given, 4, 4);
        var day = CareRules.day(CareRules.iso(given)).toString();
        var feed = owner.get("feed?day=" + day);
        var dose = feed.at("/items/0");
        assertEquals(given, CareRules.instant(dose.get("at").asString()));
        assertEquals("Bolus: 4 ünite", dose.get("title").asString());
        assertTrue(dose.get("note").asString().startsWith("Geç geldi: saat "), dose.toString());
        assertTrue(dose.get("note").asString().contains("50 dakika sonra"), dose.toString());
        assertTrue(dose.has("arrivedAt"));
        assertEquals(1, feed.get("items").size());

        var fresh = Instant.now().minus(2, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS);
        pump(fresh, 2, 2);
        var second = owner.get("feed?day=" + CareRules.day(CareRules.iso(fresh))).get("items").valueStream().filter(i -> CareRules.instant(i.get("at").asString()).equals(fresh)).findFirst().orElseThrow();
        assertEquals("check", second.get("tone").asString());
        assertTrue(second.get("note").asString().contains("henüz kesin değil"));
        assertFalse(second.has("arrivedAt"));
    }

    private void pump(Instant at, double requested, double delivered) {
        owner.ok("PUT", "pump-events", "{\"source\":{\"kind\":\"pump\",\"name\":\"Uydurma pompa\"},\"from\":\"%s\",\"to\":\"%s\",\"events\":[{\"id\":\"%s\",\"delivery\":\"bolus\",\"at\":\"%s\",\"requestedUnits\":%s,\"deliveredUnits\":%s}]}"
                .formatted(CareRules.iso(at.minusSeconds(1)), CareRules.iso(at.plusSeconds(1)), at, CareRules.iso(at), requested, delivered));
    }

    @Test
    void keepsMealPhotosWithTheMeal() {
        var meal = entry(father, today(1), "\"type\":\"meal\",\"mealName\":\"Makarna\"");
        var photos = "entries/" + meal + "/photos/";
        var first = UUID.randomUUID();
        for (var i = 0; i < 2; i++) assertEquals(204, father.jpeg("PUT", photos + first, JpegPhotoTest.PLAIN).status());
        assertEquals(List.of(first.toString()), item(aunt.get("feed"), "event:" + meal).get("photos").valueStream().map(JsonNode::asString).toList());
        assertArrayEquals(JpegPhotoTest.PLAIN, aunt.bytes(photos + first));
        assertEquals(403, aunt.jpeg("PUT", photos + UUID.randomUUID(), JpegPhotoTest.PLAIN).status(), "Kayıt ekleme izni yok");
        assertEquals(400, father.jpeg("PUT", photos + UUID.randomUUID(), new byte[] {(byte) 0xff, (byte) 0xd8, (byte) 0xff, 0}).status());
        for (var i = 0; i < 2; i++) assertEquals(204, father.jpeg("PUT", photos + UUID.randomUUID(), JpegPhotoTest.PLAIN).status());
        assertEquals(409, father.jpeg("PUT", photos + UUID.randomUUID(), JpegPhotoTest.PLAIN).status());
        assertEquals(3, father.get("entries/" + meal + "/photos").size());
        var dose = entry(father, today(1), "\"type\":\"insulin\",\"units\":1");
        assertEquals(404, father.jpeg("PUT", "entries/" + dose + "/photos/" + first, JpegPhotoTest.PLAIN).status());

        // Alan belgelerle ortaktır.
        var space = server.context.getBean(FileSpace.class);
        assertEquals(3L * JpegPhotoTest.PLAIN.length, space.usedExcept(""));
        father.ok("DELETE", photos + first, null);
        assertEquals(2, father.get("entries/" + meal + "/photos").size());
        // Öğün silinince veya başka kayda çevrilince fotoğrafı da silinir.
        father.ok("PUT", "entries/" + meal, "{\"type\":\"fingerstick\",\"effectiveAt\":\"" + today(1) + "\",\"glucoseMgDl\":110}");
        var db = server.context.getBean(JdbcClient.class);
        assertEquals(0, db.sql("SELECT (SELECT COUNT(*) FROM sealed_photo) + (SELECT COUNT(*) FROM sealed_document)").query(Integer.class).single());
        var other = entry(father, today(1), "\"type\":\"meal\",\"mealName\":\"Elma\"");
        assertEquals(204, father.jpeg("PUT", "entries/" + other + "/photos/" + first, JpegPhotoTest.PLAIN).status());
        father.ok("DELETE", "entries/" + other, null);
        assertEquals(0, space.usedExcept(""));
        assertEquals(0, db.sql("SELECT COUNT(*) FROM sealed_document").query(Integer.class).single());
    }

    @Test
    void newsFollowPermissionAndChoice() throws Exception {
        var after = CareRules.iso(Instant.now().minusSeconds(60)).replace("+", "%2B");
        entry(father, today(0), "\"type\":\"meal\",\"mealName\":\"Gizli öğün\"");
        entry(father, today(0), "\"type\":\"insulin\",\"units\":1");
        write(father, "Gizli mesaj", null, null);
        Thread.sleep(3100);
        assertEquals(List.of("Baba aile akışına yazdı"), titles(aunt, after));
        aunt.ok("PUT", "feed/choice", "{\"messages\":false,\"records\":true,\"tasks\":false}");
        assertEquals(List.of("Baba öğün ekledi"), titles(aunt, after));
        owner.ok("PUT", "feed/choice", "{\"messages\":true,\"records\":true,\"tasks\":true}");
        assertEquals(3, titles(owner, after).size());
        assertEquals(List.of(), titles(father, after), "Kendi yazdığı haber değildir");
        var next = aunt.get("feed/news?after=" + after).get("until").asString().replace("+", "%2B");
        assertEquals(List.of(), titles(aunt, next));
        assertEquals(List.of(), titles(aunt, null));
        assertTrue(aunt.get("feed/choice").get("records").asBoolean());
        assertEquals(400, aunt.send("PUT", "feed/choice", "{\"messages\":true}").status());
    }

    private static List<String> titles(Phone phone, String after) {
        return phone.get("feed/news" + (after == null ? "" : "?after=" + after)).get("news").valueStream().map(n -> n.get("title").asString()).toList();
    }

    @Test
    void withdrawnSignalLeavesTheFeed() {
        aunt.ok("PUT", "attention", "{\"kind\":\"handling\"}");
        aunt.ok("PUT", "attention", "{\"kind\":\"handling\"}");
        assertEquals(1, father.get("feed").get("items").size());
        assertEquals("Teyze ilgileniyor", father.get("feed").at("/items/0/title").asString());
        aunt.ok("DELETE", "attention", null);
        assertEquals(0, father.get("feed").get("items").size());
    }
}
