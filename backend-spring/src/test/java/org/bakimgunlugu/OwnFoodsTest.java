package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;

/** Kişinin etiketten kaydettiği besinler. */
class OwnFoodsTest {
    @TempDir
    Path folder;

    private static String food(String name, String carbs, String portion, String measure) {
        return "{\"name\":\"%s\",\"carbsPer100g\":%s,\"portion\":%s,\"measure\":\"%s\"}".formatted(name, carbs, portion, measure);
    }

    private static java.util.List<JsonNode> own(PersonalServer.Phone phone) {
        return StreamSupport.stream(phone.get("foods").get("foods").spliterator(), false).filter(f -> f.has("own")).toList();
    }

    @Test
    void savesReplacesAndDeletesOwnFoods() throws Exception {
        String biscuit = UUID.randomUUID().toString(), milk = UUID.randomUUID().toString(), newer = UUID.randomUUID().toString();
        try (var server = new PersonalServer(folder)) {
            var phone = server.owner();
            assertTrue(own(phone).isEmpty());
            assertEquals(0.2, phone.get("foods").get("labelMargin").asDouble());
            phone.ok("PUT", "foods/" + biscuit, food(" Yulaflı Bisküvi ", "62.5", "25", "g"));
            phone.ok("PUT", "foods/" + milk, food("Çikolatalı süt", "10.6", "null", "ml"));
            var saved = own(phone);
            assertEquals("Çikolatalı süt", saved.get(0).get("name").asString());
            assertEquals("ml", saved.get(0).get("measure").asString());
            assertTrue(saved.get(0).get("portions").isEmpty());
            assertEquals("{\"id\":\"%s\",\"name\":\"Yulaflı Bisküvi\",\"carbsPer100g\":62.5,\"margin\":0.2,\"portions\":[{\"label\":\"porsiyon\",\"grams\":25.0}],\"measure\":\"g\",\"own\":true}"
                    .formatted(biscuit), saved.get(1).toString());

            phone.ok("PUT", "foods/" + newer, food("YULAFLI BİSKÜVİ", "58", "25", "g"));
            assertEquals(java.util.List.of(milk, newer), own(phone).stream().map(f -> f.get("id").asString()).toList());
            phone.ok("DELETE", "foods/" + milk, null);
            assertEquals(1, own(phone).size());
            // Liste şifreli saklanır.
            for (var file : Files.list(folder).filter(f -> f.getFileName().toString().startsWith("kisisel.db")).toList()) {
                assertFalse(new String(Files.readAllBytes(file), StandardCharsets.UTF_8).contains("YULAFLI"));
            }
        }
    }

    @Test
    void rejectsImpossibleValues() {
        try (var server = new PersonalServer(folder)) {
            var phone = server.owner();
            var path = "foods/" + UUID.randomUUID();
            for (var bad : new String[] {food(" ", "10", "null", "g"), food("x", "101", "null", "g"), food("x", "151", "null", "ml"), food("x", "-1", "null", "g"),
                food("x", "null", "null", "g"), food("x", "10", "0", "g"), food("x", "10", "null", "kg"), food("x".repeat(101), "10", "null", "g")}) {
                assertEquals(400, phone.send("PUT", path, bad).status(), bad);
            }
            assertTrue(own(phone).isEmpty());
            phone.ok("PUT", path, food("Şurup", "130", "null", "ml"));
        }
    }
}
