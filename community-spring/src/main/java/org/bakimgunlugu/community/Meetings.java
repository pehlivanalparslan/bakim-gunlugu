package org.bakimgunlugu.community;

import static org.bakimgunlugu.community.Texts.tr;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

/**
 * Yalnız sesli toplantı. 18 yaş altı katılamaz. Denetçi başlatır; denetçisiz kalan toplantı kendiliğinden kapanır. Kayıt alınmaz.
 */
@Component
class Meetings {
    static final int MAX_PEOPLE = 50;
    private static final int MAX_AHEAD_DAYS = 90;
    private static final String SELECT = "SELECT id, title, about, starts_at, state, moderator_seen_at FROM meeting ";

    private record Meeting(String id, String title, String about, long startsAt, String state, Long moderatorSeenAt) {}

    record View(String id, String title, String about, String startsAt, String state) {}

    record NewMeeting(String title, String about, OffsetDateTime startsAt) {}

    /** silenced: engel nedeniyle sesi çalınmayacak kişiler. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Ticket(String url, String token, List<String> silenced) {}

    private final JdbcClient db;
    private final MeetingServer server;
    private final Members members;
    private final Moderation moderation;
    private final PostRules rules;
    private final Clock clock;
    private final Duration alone;

    Meetings(JdbcClient db, MeetingServer server, Members members, Moderation moderation, PostRules rules, Clock clock, @Value("${meetings.without-moderator}") Duration alone) {
        this.db = db;
        this.server = server;
        this.members = members;
        this.moderation = moderation;
        this.rules = rules;
        this.clock = clock;
        this.alone = alone;
    }

    List<View> list(Member me) {
        requireAdult(me);
        return db.sql(SELECT + "WHERE state <> 'ended' ORDER BY starts_at").query(Meeting.class).list().stream()
                .map(m -> new View(m.id(), m.title(), m.about(), Times.iso(m.startsAt()), m.state())).toList();
    }

    void plan(Member me, UUID id, NewMeeting input) {
        me.requireModerator();
        if (input.title() == null || input.title().isBlank() || input.title().length() > 80 || input.about() == null || input.about().isBlank() || input.about().length() > 300) {
            throw Refusal.invalid("length", tr("Başlık en çok 80, açıklama en çok 300 karakter olmalı ve boş kalmamalı"));
        }
        rules.check(input.title() + "\n" + input.about(), Space.ADULT, true);
        var now = clock.instant();
        if (input.startsAt() == null || input.startsAt().toInstant().isBefore(now.minus(Duration.ofHours(1))) || input.startsAt().toInstant().isAfter(now.plus(Duration.ofDays(MAX_AHEAD_DAYS)))) {
            throw Refusal.invalid("time", tr("Toplantı zamanı bugün ile 90 gün sonrası arasında olmalı"));
        }
        db.sql("INSERT INTO meeting (id, title, about, starts_at, state) VALUES (:id, :title, :about, :at, 'planned') ON CONFLICT DO NOTHING")
                .param("id", id.toString()).param("title", input.title().strip()).param("about", input.about().strip()).param("at", input.startsAt().toInstant().toEpochMilli()).update();
    }

    void open(Member me, UUID id) {
        me.requireModerator();
        requireServer();
        var meeting = find(id).filter(m -> !"ended".equals(m.state())).orElseThrow(Refusal::missing);
        if ("open".equals(meeting.state())) return;
        try {
            server.create(meeting.id(), MAX_PEOPLE);
        } catch (RestClientException e) {
            LoggerFactory.getLogger(Meetings.class).warn("Toplantı odası açılamadı: {}", e.getClass().getSimpleName());
            throw new Refusal(HttpStatus.SERVICE_UNAVAILABLE, "meeting-server-down", tr("Toplantı sunucusuna ulaşılamadı. Biraz sonra yeniden deneyin"));
        }
        db.sql("UPDATE meeting SET state = 'open', moderator_seen_at = :now WHERE id = :id AND state = 'planned'").param("now", clock.millis()).param("id", meeting.id()).update();
        moderation.log(me, Moderation.Action.MEETING_OPENED, null, meeting.title(), null);
    }

    Ticket join(Member me, UUID id) {
        requireAdult(me);
        me.requireActive(clock.instant());
        requireServer();
        var meeting = find(id).filter(m -> "open".equals(m.state())).orElseThrow(() -> new Refusal(HttpStatus.CONFLICT, "not-open", tr("Toplantı açık değil. Denetçi başlatınca katılabilirsiniz")));
        if (db.sql("SELECT COUNT(*) FROM meeting_removed WHERE meeting_id = :meeting AND member_id = :me").param("meeting", meeting.id()).param("me", me.id()).query(Integer.class).single() > 0) {
            throw Refusal.forbidden("removed", tr("Bu toplantıdan çıkarıldınız, yeniden katılamazsınız"));
        }
        return new Ticket(server.browserUrl(), server.ticket(meeting.id(), me), members.silenced(me));
    }

    void end(Member me, UUID id) {
        me.requireModerator();
        find(id).filter(m -> !"ended".equals(m.state())).ifPresent(m -> {
            close(m);
            moderation.log(me, Moderation.Action.MEETING_ENDED, null, m.title(), null);
        });
    }

    /** Çıkarılan kişi aynı toplantıya yeniden katılamaz. */
    void remove(Member me, UUID id, Member other) {
        me.requireModerator();
        if (other.moderator()) throw Refusal.forbidden("moderator", tr("Denetçi toplantıdan çıkarılamaz"));
        var meeting = find(id).filter(m -> "open".equals(m.state())).orElseThrow(Refusal::missing);
        db.sql("INSERT INTO meeting_removed (meeting_id, member_id) VALUES (:meeting, :member) ON CONFLICT DO NOTHING").param("meeting", meeting.id()).param("member", other.id()).update();
        server.remove(meeting.id(), other.id());
        moderation.log(me, Moderation.Action.MEETING_REMOVED, other.name(), meeting.title(), null);
    }

    /**
     * Denetçinin odada olup olmadığı toplantı sunucusuna sorulur. Sunucu yanıt vermezse de denetçi yok sayılır.
     * Askıya alınan, çıkarılan veya hesabını silen kişi hâlâ odadaysa çıkarılır.
     */
    @Scheduled(fixedDelayString = "${meetings.check}")
    void watch() {
        for (var meeting : db.sql(SELECT + "WHERE state = 'open'").query(Meeting.class).list()) {
            var moderated = false;
            try {
                for (var person : server.people(meeting.id())) {
                    var member = members.find(person);
                    if (member.isEmpty() || member.get().suspended(clock.instant()) || !member.get().adult(clock.instant()) || isRemoved(meeting.id(), person)) server.remove(meeting.id(), person);
                    else moderated |= member.get().moderator();
                }
            } catch (RuntimeException e) {
                LoggerFactory.getLogger(Meetings.class).warn("Toplantı sunucusuna ulaşılamadı: {}", e.getClass().getSimpleName());
            }
            if (moderated) db.sql("UPDATE meeting SET moderator_seen_at = :now WHERE id = :id").param("now", clock.millis()).param("id", meeting.id()).update();
            else if (clock.millis() - meeting.moderatorSeenAt() > alone.toMillis()) close(meeting);
        }
    }

    private boolean isRemoved(String meeting, String person) {
        return db.sql("SELECT COUNT(*) FROM meeting_removed WHERE meeting_id = :meeting AND member_id = :person").param("meeting", meeting).param("person", person).query(Integer.class).single() > 0;
    }

    private void close(Meeting meeting) {
        db.sql("UPDATE meeting SET state = 'ended' WHERE id = :id").param("id", meeting.id()).update();
        if ("open".equals(meeting.state())) server.delete(meeting.id());
    }

    private Optional<Meeting> find(UUID id) {
        return db.sql(SELECT + "WHERE id = :id").param("id", id.toString()).query(Meeting.class).optional();
    }

    private void requireAdult(Member me) {
        if (!me.adult(clock.instant())) throw Refusal.forbidden("adults-only", tr("Canlı toplantılar yalnız 18 yaş ve üstüne açıktır"));
    }

    private void requireServer() {
        if (!server.ready()) throw new Refusal(HttpStatus.CONFLICT, "no-meeting-server", tr("Toplantı sunucusu kurulmadı"));
    }
}
