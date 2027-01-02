package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Kişi kendi verisini eksiksiz indirir; kayıtlar uydurmadır. */
class DiaryExportTest {
    @TempDir
    Path folder;

    @Test
    void holdsEveryRecordButNoSecrets() throws Exception {
        try (var server = new PersonalServer(folder)) {
            var owner = server.owner();
            var at = CareRules.iso(Instant.now().minusSeconds(60));
            var meal = UUID.randomUUID();
            var photo = UUID.randomUUID();
            owner.ok("PUT", "entries/" + meal, "{\"type\":\"meal\",\"effectiveAt\":\"" + at + "\",\"mealName\":\"Uydurma bulgur\"}");
            assertEquals(204, owner.jpeg("PUT", "entries/" + meal + "/photos/" + photo, JpegPhotoTest.PLAIN).status());
            owner.ok("PUT", "feed/messages/" + UUID.randomUUID(), "{\"text\":\"Uydurma mesaj\"}");
            owner.ok("PUT", "glucose", "{\"source\":\"Dexcom\",\"readings\":[{\"at\":\"" + at + "\",\"mgDl\":117}]}");
            owner.ok("PUT", "foods/" + UUID.randomUUID(), "{\"name\":\"Uydurma börek\",\"carbsPer100g\":30,\"portion\":100,\"measure\":\"g\"}");
            var document = UUID.randomUUID();
            var file = UUID.randomUUID();
            var health = server.context.getBean(HealthFile.class);
            var db = server.context.getBean(JdbcClient.class);
            var seal = server.context.getBean(Seal.class);
            db.sql("INSERT INTO sealed_health (id, payload) VALUES (:id, :payload)").param("id", "document/" + document)
                    .param("payload", seal.close("health/document/" + document, "{\"title\":\"Uydurma rapor\"}".getBytes(StandardCharsets.UTF_8))).update();
            var bytes = new byte[] {'%', 'P', 'D', 'F', 1, 2, 3};
            assertEquals(HealthFile.Added.DONE, health.addFile(document, file, new HealthFile.Content("application/pdf", bytes), null));
            db.sql("INSERT INTO live_push (id, payload) VALUES (1, :payload)").param("payload", seal.close("live-push", "{\"password\":\"gizli-sifre\"}".getBytes(StandardCharsets.UTF_8))).update();

            var files = new HashMap<String, byte[]>();
            try (var zip = new ZipInputStream(new ByteArrayInputStream(owner.bytes("export")))) {
                for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) files.put(entry.getName(), zip.readAllBytes());
            }
            assertTrue(text(files.get("kayitlar.json")).contains("Uydurma bulgur"));
            assertTrue(text(files.get("sensor-olcumleri.json")).contains("117"));
            assertTrue(text(files.get("besinler.json")).contains("Uydurma börek"));
            assertTrue(text(files.get("saglik.json")).contains("Uydurma rapor"));
            assertArrayEquals(bytes, files.get("belgeler/" + document + "/" + file + ".pdf"));
            assertTrue(text(files.get("aile-akisi.json")).contains("Uydurma mesaj"));
            assertArrayEquals(JpegPhotoTest.PLAIN, files.get("ogun-fotograflari/" + meal + "/" + photo + ".jpg"));
            for (var content : files.values()) assertFalse(text(content).contains("gizli-sifre"));
            assertTrue(owner.get("members/log").toString().contains("Bütün kayıtlar indirildi"));
            assertEquals(401, server.phone().status("GET", "export"));

            // Yeni bir şifreli tablo ya indirilir ya da neden indirilmediği yazılır.
            var sealed = new TreeSet<>(db.sql("SELECT name FROM sqlite_master WHERE type = 'table' AND (sql LIKE '%payload%' OR sql LIKE '%info BLOB%')").query(String.class).list());
            sealed.removeAll(DiaryExport.tables());
            sealed.removeAll(DiaryExport.LEFT_OUT.keySet());
            assertEquals(new TreeSet<String>(), sealed);
        }
    }

    private static String text(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
