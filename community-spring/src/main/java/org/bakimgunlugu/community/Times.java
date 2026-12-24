package org.bakimgunlugu.community;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

final class Times {
    private Times() {}

    static String iso(long millis) {
        return Instant.ofEpochMilli(millis).truncatedTo(ChronoUnit.SECONDS).atZone(Launch.TURKEY).toOffsetDateTime().toString();
    }
}
