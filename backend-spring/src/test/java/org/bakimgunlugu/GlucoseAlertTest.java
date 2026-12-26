package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** iPhone'daki AlertCasesTests.swift ile aynı örnekler. */
class GlucoseAlertTest {
    private static final ZoneId ISTANBUL = ZoneId.of("Europe/Istanbul");
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void rulesMatchThePhone() throws Exception {
        var cases = json.readTree(Files.readString(Path.of("../contract/alert-cases.json")));
        var now = Instant.parse("2026-12-23T09:00:00Z");
        for (var c : cases.get("alerts")) {
            var readings = new ArrayList<LiveReading>();
            c.get("readings").forEach(r -> readings.add(new LiveReading(now.minusSeconds(r.get(0).asLong() * 60), r.get(1).asInt(), null)));
            var alert = GlucoseAlert.of(readings, json.treeToValue(c.get("limits"), GlucoseAlert.Limits.class), ISTANBUL, now);
            assertEquals(c.get("kind").asString(null), alert.map(a -> a.kind().name()).orElse(null), c.get("name").asString());
        }
        for (var c : cases.get("profiles")) {
            var profiles = json.treeToValue(c.get("profiles"), GlucoseAlert.Profiles.class);
            assertEquals(c.get("low").asInt(), profiles.at(OffsetDateTime.parse(c.get("at").asString()).toInstant(), ISTANBUL).low(), c.get("name").asString());
        }
    }
}
