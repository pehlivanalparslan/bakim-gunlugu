package org.bakimgunlugu.community;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Saklama süreleri. Karar bekleyen bildirim ve bildirildiği için gizlenen yazı süre dolsa da silinmez. */
@Component
class Cleanup {
    private static final Duration CHAT = Duration.ofDays(30);
    private static final Duration DECIDED = Duration.ofDays(90);

    private final JdbcClient db;
    private final Clock clock;

    Cleanup(JdbcClient db, Clock clock) {
        this.db = db;
        this.clock = clock;
    }

    @Scheduled(fixedDelay = 6, timeUnit = TimeUnit.HOURS)
    void run() {
        var decided = clock.instant().minus(DECIDED).toEpochMilli();
        db.sql("DELETE FROM post WHERE kind = 'message' AND state = 'visible' AND created_at < :limit").param("limit", clock.instant().minus(CHAT).toEpochMilli()).update();
        db.sql("DELETE FROM post WHERE question_id IN (SELECT id FROM post WHERE state = 'removed' AND decided_at < :limit)").param("limit", decided).update();
        db.sql("DELETE FROM post WHERE state = 'removed' AND decided_at < :limit").param("limit", decided).update();
        db.sql("DELETE FROM report WHERE decided_at < :limit").param("limit", decided).update();
        db.sql("DELETE FROM decision WHERE at < :limit").param("limit", decided).update();
        db.sql("DELETE FROM meeting_removed WHERE meeting_id IN (SELECT id FROM meeting WHERE state = 'ended' AND starts_at < :limit)").param("limit", decided).update();
        db.sql("DELETE FROM meeting WHERE state = 'ended' AND starts_at < :limit").param("limit", decided).update();
    }
}
