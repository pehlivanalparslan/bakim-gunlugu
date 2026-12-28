package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.bakimgunlugu.Glucose.Reading;
import org.bakimgunlugu.PersonalServer.Phone;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Televizyon ve gece ekranı: eşleme, yalnız şekeri görme ve kaldırma. */
class ScreenTest {
    private static final Instant NOW = Instant.parse("2026-12-26T01:00:00Z");

    @TempDir
    Path folder;

    private static String code(Phone owner, String name) {
        return owner.ok("POST", "screens", "{\"name\":\"" + name + "\"}").json().get("code").asString();
    }

    private static String pairing(String code) {
        return "{\"code\":\"" + code + "\"}";
    }

    @Test
    void screenSeesOnlyGlucoseUntilRemoved() {
        try (var server = new PersonalServer(folder)) {
            var owner = server.owner();
            owner.ok("PUT", "glucose", "{\"source\":\"Dexcom\",\"readings\":[{\"at\":\"" + CareRules.iso(Instant.now().minusSeconds(60)) + "\",\"mgDl\":117}]}");
            owner.ok("PUT", "entries/" + UUID.randomUUID(), "{\"type\":\"insulin\",\"effectiveAt\":\"" + CareRules.iso(Instant.now().minusSeconds(60)) + "\",\"units\":4}");
            var tv = server.phone();
            assertEquals(401, tv.status("GET", "screen"));
            assertFalse(tv.get("session").has("screen"));

            var code = code(owner, "Salon");
            assertFalse(owner.get("screens").get(0).get("paired").asBoolean());
            // Küçük harf ve boşlukla yazılsa da olur.
            tv.ok("POST", "screen", pairing(code.toLowerCase().replace("-", " ")));
            var session = tv.get("session");
            assertTrue(session.get("screen").asBoolean());
            assertFalse(session.get("signedIn").asBoolean());
            var view = tv.get("screen");
            assertEquals(117, view.at("/readings/0/mgDl").asInt());
            assertEquals(List.of("now", "readings"), view.propertyNames().stream().sorted().toList(), "Şekerden başka bilgi gitmez");
            owner.ok("PUT", "target", "{\"lowMgDl\":80,\"highMgDl\":160,\"goalPercent\":70}");
            assertEquals(160, tv.get("screen").at("/target/highMgDl").asInt(), "Grafik kişinin kendi aralığını gösterir");
            for (var path : List.of("days/today", "reports/7", "members", "screens", "care", "tasks", "foods", "live-push")) assertEquals(401, tv.status("GET", path), path);
            assertEquals(401, tv.send("PUT", "entries/" + UUID.randomUUID(), "{}").status());

            // Kod bir kez kullanılır.
            assertEquals(403, server.phone().send("POST", "screen", pairing(code)).status());

            var screen = owner.get("screens").get(0);
            assertEquals("Salon", screen.get("name").asString());
            assertTrue(screen.get("paired").asBoolean());
            owner.ok("DELETE", "screens/" + screen.get("id").asString(), null);
            assertEquals(401, tv.status("GET", "screen"));
            assertFalse(tv.get("session").has("screen"));
            var log = owner.get("members/log").toString();
            assertTrue(log.contains("Salon ekranı bağlandı") && log.contains("Salon ekranı kaldırıldı"), log);
        }
    }

    @Test
    void screenCanLeaveAndSurvivesRestart() {
        Phone owner;
        try (var server = new PersonalServer(folder)) {
            owner = server.owner();
            var tv = server.phone();
            tv.ok("POST", "screen", pairing(code(owner, "Yatak odası")));
            tv.ok("DELETE", "screen", null);
            assertEquals(401, tv.status("GET", "screen"));
            assertEquals(0, owner.get("screens").size());
            assertEquals(400, owner.send("POST", "screens", "{\"name\":\" \"}").status());
            tv.ok("POST", "screen", pairing(code(owner, "Salon")));
        }
        try (var server = new PersonalServer(folder)) {
            var signedIn = server.phone();
            signedIn.ok("POST", "session", "{\"password\":\"" + PersonalServer.PASSWORD + "\"}");
            assertTrue(signedIn.get("screens").get(0).get("paired").asBoolean());
        }
    }

    /** Yanlış kodlar yavaşlatılır, ama kimsenin girişini kilitlemez. */
    @Test
    void wrongCodesAreSlowedWithoutLockingSignIn() {
        try (var server = new PersonalServer(folder)) {
            var owner = server.owner();
            var guest = MembersTest.add(server, owner, UUID.randomUUID(), MembersTest.member("Teyze", "carer", Duration.ofDays(2), "glucose"));
            assertEquals(403, guest.status("GET", "screens"), "Ekranı yalnız günlük sahibi ekler");
            assertEquals(403, guest.status("POST", "screens"));
            var code = code(owner, "Salon");
            var stranger = server.phone();
            for (var i = 0; i < 5; i++) assertEquals(403, stranger.send("POST", "screen", pairing("AAAA-AAAA")).status());
            assertEquals(429, stranger.send("POST", "screen", pairing(code)).status());
            assertEquals(204, stranger.send("POST", "session", "{\"password\":\"" + PersonalServer.PASSWORD + "\"}").status());
        }
    }

    private static List<Reading> every5Minutes(String source, int... values) {
        return IntStream.range(0, values.length).mapToObj(i -> new Reading(NOW.minusSeconds((values.length - 1 - i) * 300L), values[i], source)).toList();
    }

    @Test
    void trendNeedsThreeReadingsAndFollowsTheSlope() {
        assertNull(ScreenController.View.of(NOW, List.of(), null).trend());
        assertNull(ScreenController.View.of(NOW, every5Minutes("a", 100, 130), null).trend());
        assertEquals("flat", ScreenController.View.of(NOW, every5Minutes("a", 100, 102, 104, 103), null).trend());
        assertEquals("slightDown", ScreenController.View.of(NOW, every5Minutes("a", 122, 115, 108, 100), null).trend());
        assertEquals("up", ScreenController.View.of(NOW, every5Minutes("a", 100, 112, 125, 137), null).trend());
        assertEquals("doubleDown", ScreenController.View.of(NOW, every5Minutes("a", 200, 180, 160, 150), null).trend());
    }

    @Test
    void showsOneSourceFromTheLastThreeHours() {
        var old = new Reading(NOW.minus(Duration.ofHours(4)), 90, "a");
        var other = new Reading(NOW.minusSeconds(90), 300, "b");
        var future = new Reading(NOW.plusSeconds(600), 50, "b");
        var view = ScreenController.View.of(NOW, List.of(old, other, new Reading(NOW, 100, "a"), future), null);
        assertEquals(List.of(100), view.readings().stream().map(ScreenController.Dot::mgDl).toList());
    }
}
