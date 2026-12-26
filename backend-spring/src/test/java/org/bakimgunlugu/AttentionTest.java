package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

/** Düşük şekerle kimin ilgilendiği: kim görür, kim yazar, ne zaman biter. */
class AttentionTest {
    private static final String HANDLING = "{\"kind\":\"handling\"}", HELP = "{\"kind\":\"help\"}";

    @TempDir
    Path folder;

    @Test
    void latestSignalIsSharedWithEveryoneWhoSeesGlucose() {
        try (var server = new PersonalServer(folder)) {
            var owner = server.owner();
            var aunt = MembersTest.add(server, owner, UUID.randomUUID(), MembersTest.member("Teyze", "carer", Duration.ofDays(2), "glucose"));
            var school = MembersTest.add(server, owner, UUID.randomUUID(), MembersTest.member("Öğretmen", "school", Duration.ofDays(2), "card"));
            assertFalse(owner.get("attention").has("signal"));

            aunt.ok("PUT", "attention", HANDLING);
            var seen = owner.get("attention").get("signal");
            assertEquals("handling", seen.get("kind").asString());
            assertEquals("Teyze", seen.get("person").asString());
            assertFalse(seen.get("mine").asBoolean());
            assertTrue(aunt.get("attention").at("/signal/mine").asBoolean());
            // Yeniden denenen istek ikinci bildirim olmaz.
            aunt.ok("PUT", "attention", HANDLING);
            assertEquals(seen.get("id"), owner.get("attention").at("/signal/id"));

            // Başkasının haberi geri alınamaz; yeni haber öncekinin yerine geçer.
            owner.ok("DELETE", "attention", null);
            assertTrue(owner.get("attention").has("signal"));
            owner.ok("PUT", "attention", HELP);
            assertEquals("help", aunt.get("attention").at("/signal/kind").asString());
            owner.ok("DELETE", "attention", null);
            assertFalse(aunt.get("attention").has("signal"));

            for (var method : new String[] {"GET", "PUT", "DELETE"}) assertEquals(403, school.send(method, "attention", method.equals("PUT") ? HELP : null).status());
            assertEquals(401, server.phone().status("GET", "attention"));
            assertEquals(400, owner.send("PUT", "attention", "{}").status());
            assertEquals(400, owner.send("PUT", "attention", "{\"kind\":\"baska\"}").status());
        }
    }

    @Test
    void signalEndsByItself() {
        try (var server = new PersonalServer(folder)) {
            var start = Instant.now();
            var person = Person.owner("Anne");
            at(server, start).tell(person, Attention.Kind.HANDLING);
            assertEquals("Anne", at(server, start.plus(Duration.ofMinutes(29))).view(person).signal().person());
            assertEquals(null, at(server, start.plus(Attention.LIFE)).view(person).signal());
        }
    }

    private static Attention at(PersonalServer server, Instant now) {
        var beans = server.context;
        return new Attention(beans.getBean(JdbcClient.class), beans.getBean(Seal.class), beans.getBean(JsonMapper.class), Clock.fixed(now, ZoneOffset.UTC));
    }
}
