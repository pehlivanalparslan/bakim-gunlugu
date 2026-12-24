package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.bakimgunlugu.PersonalServer.Answer;
import org.bakimgunlugu.PersonalServer.Phone;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;

/** Bakım devri: tek sorumlu, tek işlem ve teyitsiz miktarın toplama sıfır katkısı. */
class TasksTest {
    @TempDir
    Path folder;

    private PersonalServer server;
    private Phone parent, teacher, aunt;
    private final UUID teacherId = UUID.randomUUID(), auntId = UUID.randomUUID();
    private final UUID task = UUID.randomUUID();

    @BeforeEach
    void start() {
        server = new PersonalServer(folder);
        parent = server.owner();
        teacher = MembersTest.add(server, parent, teacherId, MembersTest.member("Öğretmen", "school", Duration.ofDays(30), "card", "tasks"));
        aunt = MembersTest.add(server, parent, auntId, MembersTest.member("Teyze", "carer", Duration.ofDays(3), "insulin", "tasks"));
        parent.ok("PUT", "tasks/" + task, insulinTask(teacherId, auntId));
    }

    @AfterEach
    void stop() {
        server.close();
    }

    private static String insulinTask(UUID... audience) {
        return "{\"kind\":\"insulin\",\"title\":\"Öğle dozu\",\"note\":\"Yemekten önce\",\"plannedUnits\":3,\"audience\":[%s]}"
                .formatted(String.join(",", java.util.Arrays.stream(audience).map(a -> "\"" + a + "\"").toList()));
    }

    private Answer act(Phone phone, UUID request, String body) {
        return phone.send("PUT", "tasks/" + task + "/actions/" + request, body);
    }

    private JsonNode act(Phone phone, String body) {
        var answer = act(phone, UUID.randomUUID(), body);
        assertEquals(200, answer.status(), answer.text());
        return answer.json();
    }

    private static String action(String name, int version, String... more) {
        return "{\"action\":\"" + name + "\",\"version\":" + version + (more.length == 0 ? "" : "," + String.join(",", more)) + "}";
    }

    private static JsonNode only(Phone phone) {
        var tasks = phone.get("tasks").get("tasks");
        assertEquals(1, tasks.size());
        return tasks.get(0);
    }

    private double total() {
        // Test gece yarısından sonra çalışırsa bir saat önceki kayıt dündedir.
        var today = parent.get("days/today");
        return today.at("/summary/total").asDouble(0) + parent.get("days/" + java.time.LocalDate.parse(today.get("day").asString()).minusDays(1)).at("/summary/total").asDouble(0);
    }

    private static String stage(JsonNode task, String code) {
        return task.get("stages").valueStream().filter(s -> s.get("code").asString().equals(code)).findFirst().orElseThrow().get("state").asString();
    }

    private void pump(double units, Instant at) {
        parent.ok("PUT", "pump-events", """
                {"source":{"kind":"pump","name":"Deneme pompası"},"from":"%s","to":"%s","events":[{"id":"b1","delivery":"bolus","at":"%s","requestedUnits":3,"deliveredUnits":%s}]}"""
                .formatted(CareRules.iso(at.minusSeconds(3600)), CareRules.iso(at.plusSeconds(1)), CareRules.iso(at), units));
    }

    /** Uzun etkili insülin görevi yakındaki bolusla eşleşmez, günlüğe uzun etkili yazılır ve doz hesabını durdurmaz. */
    @Test
    void longActingTaskStaysApartFromBolus() {
        var id = UUID.randomUUID();
        parent.ok("PUT", "tasks/" + id, insulinTask(auntId).replace("\"insulin\"", "\"longInsulin\""));
        parent.ok("PUT", "entries/" + UUID.randomUUID(), "{\"type\":\"insulin\",\"effectiveAt\":\"%s\",\"units\":3}".formatted(CareRules.iso(Instant.now().minusSeconds(300))));
        var report = aunt.send("PUT", "tasks/" + id + "/actions/" + UUID.randomUUID(), action("report", 1, "\"outcome\":\"done\"", "\"units\":14"));
        assertEquals(200, report.status(), report.text());
        assertEquals(0, report.json().get("candidates").size());
        var request = UUID.randomUUID();
        var added = parent.send("PUT", "tasks/" + id + "/actions/" + request, action("record", 2));
        assertEquals(200, added.status(), added.text());
        assertEquals("recorded", added.json().get("status").asString());
        var today = parent.get("days/today");
        assertEquals(14, today.at("/summary/longActing").asDouble());
        assertEquals(17, total());
        assertEquals("longActing", today.get("events").valueStream().filter(e -> e.get("id").asString().equals(request.toString())).findFirst().orElseThrow().get("delivery").asString());
    }

    @Test
    void readingAndTakingAreSeparateAndAddNothing() {
        teacher.ok("PUT", "tasks/" + task + "/read", null);
        var seen = only(parent);
        assertEquals("done", stage(seen, "read"));
        assertEquals("waiting", stage(seen, "taken"));
        assertEquals(1, seen.get("version").asInt(), "Okumak sürümü değiştirmez");
        var taken = act(teacher, action("take", 1));
        assertEquals("Öğretmen ilgileniyor", only(parent).get("statusText").asString());
        assertEquals("waiting", stage(taken, "reported"));
        assertEquals("waiting", stage(taken, "confirmed"));
        assertEquals(0, total());
        assertEquals(0, parent.get("days/today").get("events").size());
    }

    @Test
    void onlyOnePersonTakesOverAtTheSameTime() throws Exception {
        try (var pool = Executors.newFixedThreadPool(8)) {
            var work = new ArrayList<Callable<Integer>>();
            for (var i = 0; i < 8; i++) {
                var phone = i % 2 == 0 ? teacher : aunt;
                work.add(() -> act(phone, UUID.randomUUID(), action("take", 1)).status());
            }
            var answers = new ArrayList<Integer>();
            for (var result : pool.invokeAll(work)) answers.add(result.get());
            assertEquals(1, answers.stream().filter(s -> s == 200).count(), answers.toString());
            assertEquals(7, answers.stream().filter(s -> s == 409).count(), answers.toString());
        }
        var task = only(parent);
        assertEquals(2, task.get("version").asInt());
        // Öteki kişi, kimde olduğunu gördükten sonra bilerek devralabilir.
        var holder = task.get("statusText").asString().startsWith("Öğretmen") ? teacher : aunt;
        var other = holder == teacher ? aunt : teacher;
        assertEquals(409, act(other, UUID.randomUUID(), action("take", 2)).status());
        assertEquals(409, act(other, UUID.randomUUID(), action("report", 2, "\"outcome\":\"done\"")).status());
        act(other, action("take", 2, "\"replace\":true"));
        var late = act(holder, UUID.randomUUID(), action("report", 2, "\"outcome\":\"done\""));
        assertEquals(409, late.status());
        assertTrue(late.detail().contains("görevi üstlendi"), late.detail());
    }

    /** Sunucudan yanıt gelmeden ağ koparsa telefon aynı isteği yineler. */
    @Test
    void repeatedRequestIsOneAction() throws Exception {
        parent.ok("PUT", "tasks/" + task, insulinTask(teacherId, auntId));
        assertEquals(409, parent.send("PUT", "tasks/" + task, insulinTask(teacherId)).status());
        act(teacher, action("take", 1));
        var request = UUID.randomUUID();
        var body = action("report", 2, "\"outcome\":\"done\"", "\"units\":3");
        try (var pool = Executors.newFixedThreadPool(6)) {
            for (var result : pool.invokeAll(java.util.Collections.nCopies(6, () -> act(teacher, request, body).status()))) assertEquals(200, result.get());
        }
        assertEquals(3, only(parent).get("version").asInt());
        assertEquals(409, act(aunt, request, body).status(), "Başkası aynı kimliği kullanamaz");
        // Günlüğe ekleme de yinelenince tek doz kalır.
        var record = UUID.randomUUID();
        for (var i = 0; i < 3; i++) assertEquals(200, act(parent, record, action("record", 3)).status());
        assertEquals(3, total());
        assertEquals(1, parent.get("days/today").get("events").size());
        assertEquals("recorded", only(parent).get("status").asString());
        // Elle eklenen doz cihaz teyidi sayılmaz.
        assertEquals("off", stage(only(parent), "confirmed"));
    }

    @Test
    void partialDoseWaitsForReviewAndTheDeviceAmountCounts() {
        var at = Instant.now().truncatedTo(ChronoUnit.SECONDS).minusSeconds(3600);
        act(teacher, action("report", 1, "\"outcome\":\"partial\"", "\"units\":2", "\"givenAt\":\"" + CareRules.iso(at) + "\"", "\"note\":\"Pompa durdu\""));
        assertEquals(0, total());
        assertEquals("review", stage(only(parent), "confirmed"));
        assertFalse(only(teacher).get("candidates").iterator().hasNext());

        // Pompa kaydı gelince toplam yalnız onun miktarıdır; bildirimle kendiliğinden birleşmez.
        pump(1.8, at.minusSeconds(120));
        var review = only(parent);
        assertEquals(1.8, total());
        assertEquals("review", review.get("status").asString());
        var event = review.at("/candidates/0/eventId").asString();
        assertTrue(review.at("/candidates/0/device").asBoolean());
        assertEquals(409, act(parent, UUID.randomUUID(), action("record", 2)).status(), "Yakındaki doz görülmeden ikinci doz eklenmez");
        assertEquals(0, only(teacher).get("candidates").size(), "İnsülin paylaşılmayan kişi pompa kaydını görmez");
        assertEquals(409, act(teacher, UUID.randomUUID(), action("link", 2, "\"eventId\":\"" + event + "\"")).status());
        assertEquals(409, act(aunt, UUID.randomUUID(), action("link", 2, "\"eventId\":\"yok\"")).status());
        var linked = act(aunt, action("link", 2, "\"eventId\":\"" + event + "\""));
        assertEquals("confirmed", linked.get("status").asString());
        assertTrue(linked.toString().contains("Bildirilen miktardan farklı"));
        assertEquals(1.8, total());

        // Aynı pompa kaydı ikinci bir göreve sayılmaz.
        var second = UUID.randomUUID();
        parent.ok("PUT", "tasks/" + second, insulinTask(auntId));
        var other = aunt.ok("PUT", "tasks/" + second + "/actions/" + UUID.randomUUID(), action("report", 1, "\"outcome\":\"done\"", "\"units\":2",
                "\"givenAt\":\"" + CareRules.iso(at) + "\"")).json();
        assertEquals(0, other.get("candidates").size());

        // Kaynak kaydı geri çekerse teyit de düşer.
        parent.ok("PUT", "pump-events", """
                {"source":{"kind":"pump","name":"Deneme pompası"},"from":"%s","to":"%s","events":[]}""".formatted(CareRules.iso(at.minusSeconds(3600)), CareRules.iso(at)));
        assertEquals("review", parent.get("tasks").get("tasks").valueStream().filter(t -> t.get("id").asString().equals(task.toString())).findFirst().orElseThrow().get("status").asString());
        assertEquals(0, total());
    }

    /** Pompanın kaydı elle eklemeden önce veya sonra gelebilir; ikisi de sessizce çift doz yazmamalı. */
    @Test
    void lateDeviceRecordIsShownForReview() {
        var at = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        act(teacher, action("report", 1, "\"outcome\":\"done\"", "\"units\":3", "\"givenAt\":\"" + CareRules.iso(at.minusSeconds(3600)) + "\""));
        act(parent, action("record", 2));
        assertTrue(only(parent).get("closed").asBoolean());
        pump(3, at.minusSeconds(3000));
        assertEquals("review", stage(only(parent), "confirmed"));
        assertFalse(only(parent).get("closed").asBoolean());
        parent.ok("PUT", "tasks/" + UUID.randomUUID(), insulinTask());

        var second = UUID.randomUUID();
        parent.ok("PUT", "tasks/" + second, insulinTask());
        parent.ok("PUT", "tasks/" + second + "/actions/" + UUID.randomUUID(), action("report", 1, "\"outcome\":\"done\"", "\"units\":3"));
        pump(3, at.minusSeconds(60));
        var refused = parent.send("PUT", "tasks/" + second + "/actions/" + UUID.randomUUID(), action("record", 2));
        assertEquals(409, refused.status());
        assertTrue(refused.detail().contains("kesinleşmemiş"), refused.detail());
    }

    @Test
    void correctionKeepsTheFirstStatement() {
        act(teacher, action("report", 1, "\"outcome\":\"done\"", "\"units\":3"));
        assertEquals(400, act(teacher, UUID.randomUUID(), action("report", 2, "\"outcome\":\"done\"", "\"units\":2")).status(), "Neden gerekli");
        assertEquals(409, act(aunt, UUID.randomUUID(), action("report", 2, "\"outcome\":\"done\"", "\"reason\":\"x\"")).status(), "Başkasının beyanını değiştiremez");
        act(parent, action("record", 2));
        assertEquals(3, total());
        var corrected = act(teacher, action("report", 3, "\"outcome\":\"partial\"", "\"units\":2", "\"reason\":\"Yanlış yazdım\""));
        var line = corrected.get("history").get(corrected.get("history").size() - 1).get("text").asString();
        assertTrue(line.contains("yapıldı, 3 ünite") && line.contains("kısmen yapıldı, 2 ünite") && line.contains("Yanlış yazdım"), line);
        assertEquals("review", only(parent).get("status").asString(), "Düzeltme eşleşmeyi kaldırır, kayıt yeniden incelenir");
        assertEquals(3, total(), "Düzeltme günlükteki kaydı kendiliğinden değiştirmez");
    }

    @Test
    void cancelledTaskStillAcceptsWhatReallyHappened() {
        act(teacher, action("take", 1));
        assertEquals(409, act(aunt, UUID.randomUUID(), action("cancel", 2)).status());
        var cancelled = act(parent, action("cancel", 2, "\"reason\":\"Okuldan erken alındı\""));
        assertEquals("cancelled", cancelled.get("status").asString());
        assertEquals(409, act(teacher, UUID.randomUUID(), action("take", 3)).status());
        act(teacher, action("report", 3, "\"outcome\":\"done\"", "\"units\":3"));
        assertEquals("review", only(parent).get("status").asString());
        assertEquals(0, total());
    }

    /** Bildirilmiş ama kaydı olmayan doz varken yeni doz hesaplanmaz: üst üste insülin verilmesin. */
    @Test
    void openInsulinStopsTheDoseCalculation() {
        parent.ok("PUT", "dose-settings", "{\"periods\":[{\"from\":\"00:00\",\"gramsPerUnit\":10,\"mgDlPerUnit\":50}],\"targetMgDl\":100,\"actionHours\":5,"
                + "\"stepUnits\":0.5,\"maxUnits\":10,\"automatic\":false}");
        parent.ok("PUT", "glucose", "{\"source\":\"A\",\"readings\":[{\"at\":\"" + CareRules.iso(Instant.now().minusSeconds(60)) + "\",\"mgDl\":100}]}");
        var question = "{\"carbsG\":60,\"dosesComplete\":true}";
        assertEquals(6, parent.ok("POST", "now", question).json().at("/dose/units").asDouble());
        act(teacher, action("take", 1));
        assertTrue(parent.ok("POST", "now", question).json().get("noDose").toString().contains("üstlenildi"));
        act(teacher, action("report", 2, "\"outcome\":\"done\"", "\"units\":3"));
        var stopped = parent.ok("POST", "now", question).json();
        assertFalse(stopped.has("dose") || stopped.has("activeUnits"), stopped.toString());
        act(parent, action("record", 3));
        var known = parent.ok("POST", "now", question).json();
        assertEquals(3, known.get("activeUnits").asDouble(), 0.05);
        assertTrue(known.has("dose"));
    }

    @Test
    void notesGoOnlyToThePeopleChosen() throws Exception {
        var secret = UUID.randomUUID();
        parent.ok("PUT", "tasks/" + secret, insulinTask(auntId).replace("Yemekten önce", "Gizli not"));
        assertEquals(1, teacher.get("tasks").get("tasks").size());
        assertEquals(404, teacher.send("PUT", "tasks/" + secret + "/read", null).status());
        assertEquals(404, teacher.send("PUT", "tasks/" + secret + "/actions/" + UUID.randomUUID(), action("take", 1)).status());
        assertEquals(2, aunt.get("tasks").get("tasks").size());
        // Sonradan eklenen kişi eski notları görmez, erişimi biten kişiye görev verilemez.
        var late = MembersTest.add(server, parent, UUID.randomUUID(), MembersTest.member("Yeni öğretmen", "school", Duration.ofDays(3), "tasks"));
        assertEquals(0, late.get("tasks").get("tasks").size());
        parent.ok("DELETE", "members/" + auntId, null);
        assertEquals(409, parent.send("PUT", "tasks/" + UUID.randomUUID(), insulinTask(auntId)).status());
        for (var bad : new String[] {"{}", insulinTask().replace("3", "300"), insulinTask().replace("insulin", "glucose"), insulinTask().replace("Öğle dozu", " ")}) {
            assertEquals(400, parent.send("PUT", "tasks/" + UUID.randomUUID(), bad).status(), bad);
        }
        assertEquals(400, act(teacher, UUID.randomUUID(), action("report", 1, "\"outcome\":\"belki\"")).status());
        assertEquals(400, act(teacher, UUID.randomUUID(), "{\"action\":\"take\"}").status());
        var text = new String(Files.readAllBytes(folder.resolve("kisisel.db")), StandardCharsets.ISO_8859_1);
        assertFalse(text.contains("Gizli not") || text.contains("plannedUnits") || text.contains("retmen"));
    }
}
