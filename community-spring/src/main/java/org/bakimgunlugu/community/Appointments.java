package org.bakimgunlugu.community;

import java.time.Clock;
import java.util.List;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Denetçileri yalnız sunucuyu kuran kişi, ayardan atar. Takma ad değil kimlik yazılır: hesabını silen denetçinin adını alan kişi
 * denetçi olmasın. Uydurma kişilere dokunmaz.
 */
@Component
class Appointments implements ApplicationRunner {
    private final JdbcClient db;
    private final Members members;
    private final List<String> ids;
    private final Clock clock;

    Appointments(JdbcClient db, Members members, @Value("${community.moderators}") List<String> ids, Clock clock) {
        this.db = db;
        this.members = members;
        this.ids = ids;
        this.clock = clock;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        db.sql("UPDATE member SET moderator = 0 WHERE password_hash IS NOT NULL").update();
        for (var id : ids) {
            var adult = members.find(id).filter(m -> m.adult(clock.instant()));
            if (adult.isEmpty()) LoggerFactory.getLogger(Appointments.class).warn("community.moderators: {} kimlikli yetişkin üye yok", id);
            else db.sql("UPDATE member SET moderator = 1 WHERE id = :id AND password_hash IS NOT NULL").param("id", id).update();
        }
    }
}
