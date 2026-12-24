package org.bakimgunlugu.community;

import static org.bakimgunlugu.community.Texts.tr;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.bakimgunlugu.community.Members.Author;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Sorular, cevaplar ve sohbet iletileri. Kimin neyi göreceğine yalnız burada karar verilir. */
@Component
class Posts {
    static final Set<String> TOPICS = Set.of("daily", "food", "sport", "devices", "school", "travel", "feelings", "other");
    private static final int MAX_TITLE = 120;
    private static final int MAX_BODY = 2000;
    private static final int MAX_MESSAGE = 500;
    private static final int PAGE = 30;
    private static final int CHAT = 100;
    private static final int QUESTIONS_A_DAY = 10;
    private static final int ANSWERS_AN_HOUR = 30;
    private static final int MESSAGES_A_MINUTE = 10;

    /** Engel iki yönlüdür; kişinin bildirdiği yazı karara kadar kendisine görünmez. */
    private static final String VISIBLE = " p.state = 'visible' AND NOT EXISTS (SELECT 1 FROM block b WHERE (b.blocker_id = :me AND b.blocked_id = p.author_id) OR (b.blocker_id = p.author_id AND b.blocked_id = :me))"
            + " AND NOT EXISTS (SELECT 1 FROM report r WHERE r.post_id = p.id AND r.reporter_id = :me AND r.decided_at IS NULL AND r.reason <> 'appeal') ";
    private static final String SELECT = "SELECT p.*, m.name AS author_name, m.moderator AS author_moderator, (SELECT COUNT(*) FROM post a WHERE a.question_id = p.id AND a.state = 'visible') AS answers "
            + "FROM post p LEFT JOIN member m ON m.id = p.author_id WHERE ";

    /** author yoksa üye ayrılmıştır. urgent: acil belirti içerir; dose: insülin miktarı içerir. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record View(String id, Space space, String topic, String title, String body, String at, Author author, boolean mine, boolean urgent, boolean dose, int answers) {}

    record Question(View question, List<View> answers) {}

    record NewPost(String topic, String title, String body, boolean notUrgent) {}

    record Chat(boolean open, List<View> messages) {}

    /** Kişinin kaldırılan yazısı: nedenini görür ve bir kez itiraz edebilir. */
    record Removed(String id, String text, String reason, String at, boolean appealed) {}

    private final JdbcClient db;
    private final PostRules rules;
    private final Moderation moderation;
    private final Clock clock;

    Posts(JdbcClient db, PostRules rules, Moderation moderation, Clock clock) {
        this.db = db;
        this.rules = rules;
        this.moderation = moderation;
        this.clock = clock;
    }

    /** before: bir önceki sayfanın son sorusunun kimliği. */
    List<View> questions(Member me, Space space, String topic, String before) {
        return db.sql(SELECT + "p.kind = 'question' AND p.space = :space AND (:topic = '' OR p.topic = :topic) "
                        + "AND (:before = '' OR p.created_at < (SELECT created_at FROM post WHERE id = :before)) AND" + VISIBLE + "ORDER BY p.created_at DESC LIMIT " + PAGE)
                .param("me", me.id()).param("space", space.name()).param("topic", topic == null ? "" : topic).param("before", before == null ? "" : before)
                .query((r, n) -> view(r, me)).list();
    }

    Question question(Member me, UUID id) {
        var question = visible(me, id.toString());
        if (question.title() == null && question.author() != null) throw Refusal.missing();
        return new Question(question, db.sql(SELECT + "p.question_id = :id AND" + VISIBLE + "ORDER BY p.created_at").param("me", me.id()).param("id", id.toString()).query((r, n) -> view(r, me)).list());
    }

    void ask(Member me, Space space, UUID id, NewPost input) {
        if (!TOPICS.contains(input.topic() == null ? "" : input.topic())) throw Refusal.invalid("topic", tr("Konu seçin"));
        text(input.title(), MAX_TITLE, tr("Başlık 1 ile 120 karakter arasında olmalı"));
        text(input.body(), MAX_BODY, tr("Soru 1 ile 2000 karakter arasında olmalı"));
        save(me, space, id, "question", null, input, QUESTIONS_A_DAY, Duration.ofDays(1));
    }

    void answer(Member me, UUID question, UUID id, NewPost input) {
        text(input.body(), MAX_BODY, tr("Cevap 1 ile 2000 karakter arasında olmalı"));
        var target = visible(me, question.toString());
        if (target.author() == null) throw new Refusal(HttpStatus.CONFLICT, "deleted", tr("Soruyu soran üye ayrıldığı için yeni cevap yazılamaz"));
        save(me, target.space(), id, "answer", question.toString(), new NewPost(null, null, input.body(), input.notUrgent()), ANSWERS_AN_HOUR, Duration.ofHours(1));
    }

    Chat chat(Member me, Space space) {
        var latest = db.sql(SELECT + "p.kind = 'message' AND p.space = :space AND" + VISIBLE + "ORDER BY p.created_at DESC LIMIT " + CHAT).param("me", me.id()).param("space", space.name())
                .query((r, n) -> view(r, me)).list();
        return new Chat(moderation.onDuty(), latest.reversed());
    }

    void say(Member me, Space space, UUID id, NewPost input) {
        text(input.body(), MAX_MESSAGE, tr("İleti 1 ile 500 karakter arasında olmalı"));
        if (!moderation.onDuty()) throw new Refusal(HttpStatus.CONFLICT, "chat-closed", tr("Sohbet, bir denetçi nöbetteyken yazmaya açılır"));
        save(me, space, id, "message", null, new NewPost(null, null, input.body(), input.notUrgent()), MESSAGES_A_MINUTE, Duration.ofMinutes(1));
    }

    /** Kişi kendi yazısını siler. Başkalarının cevap verdiği sorunun yalnız kabı kalır. */
    @Transactional
    void delete(Member me, UUID id) {
        var mine = db.sql("SELECT COUNT(*) FROM post WHERE id = :id AND author_id = :me AND state <> 'removed'").param("id", id.toString()).param("me", me.id()).query(Integer.class).single();
        if (mine == 0) throw Refusal.missing();
        db.sql("DELETE FROM post WHERE question_id = :id AND author_id = :me").param("id", id.toString()).param("me", me.id()).update();
        var emptied = db.sql("UPDATE post SET title = NULL, body = '', author_id = NULL, topic = 'other', urgent = 0, dose = 0 WHERE id = :id AND EXISTS (SELECT 1 FROM post a WHERE a.question_id = post.id)")
                .param("id", id.toString()).update();
        if (emptied == 0) db.sql("DELETE FROM post WHERE id = :id").param("id", id.toString()).update();
    }

    List<Removed> removed(Member me) {
        return db.sql("SELECT id, title, body, reason, decided_at, EXISTS (SELECT 1 FROM report r WHERE r.post_id = post.id AND r.reason = 'appeal') AS appealed FROM post WHERE author_id = :me AND state = 'removed' ORDER BY decided_at DESC")
                .param("me", me.id()).query((r, n) -> new Removed(r.getString("id"), join(r.getString("title"), r.getString("body")), r.getString("reason"), Times.iso(r.getLong("decided_at")), r.getBoolean("appealed"))).list();
    }

    View visible(Member me, String id) {
        return db.sql(SELECT + "p.id = :id AND p.space IN (:spaces) AND" + VISIBLE).param("me", me.id()).param("id", id).param("spaces", spaces(me)).query((r, n) -> view(r, me)).optional().orElseThrow(Refusal::missing);
    }

    private List<String> spaces(Member me) {
        return me.moderator() ? List.of(Space.ADULT.name(), Space.YOUTH.name()) : List.of(me.space(null, clock.instant()).name());
    }

    /** Yanıt kaybolunca aynı kimlikle yeniden gönderilen yazı ikinci kez eklenmez. */
    private void save(Member me, Space space, UUID id, String kind, String question, NewPost input, int limit, Duration window) {
        var now = clock.instant();
        me.requireActive(now);
        if (db.sql("SELECT COUNT(*) FROM post WHERE id = :id AND author_id = :me").param("id", id.toString()).param("me", me.id()).query(Integer.class).single() > 0) return;
        var recent = db.sql("SELECT COUNT(*) FROM post WHERE author_id = :me AND kind = :kind AND created_at > :since").param("me", me.id()).param("kind", kind)
                .param("since", now.minus(window).toEpochMilli()).query(Integer.class).single();
        if (recent >= limit) throw new Refusal(HttpStatus.TOO_MANY_REQUESTS, "too-many", tr("Kısa sürede çok yazdınız. Biraz sonra yeniden deneyin"));
        var text = join(input.title(), input.body());
        var marks = rules.check(text, space, input.notUrgent());
        var added = db.sql("INSERT INTO post (id, kind, space, question_id, author_id, topic, title, body, created_at, urgent, dose) "
                        + "VALUES (:id, :kind, :space, :question, :me, :topic, :title, :body, :now, :urgent, :dose) ON CONFLICT DO NOTHING")
                .param("id", id.toString()).param("kind", kind).param("space", space.name()).param("question", question).param("me", me.id()).param("topic", input.topic())
                .param("title", input.title() == null ? null : input.title().strip()).param("body", input.body().strip()).param("now", now.toEpochMilli())
                .param("urgent", marks.urgent() ? 1 : 0).param("dose", marks.dose() ? 1 : 0).update();
        if (added == 0) throw new Refusal(HttpStatus.CONFLICT, "id-taken", tr("Yazı gönderilemedi. Yeniden deneyin"));
        if (marks.urgent()) moderation.flagUrgent(id.toString(), me.id(), space, text);
    }

    private static void text(String value, int max, String message) {
        if (value == null || value.isBlank() || value.strip().length() > max) throw Refusal.invalid("length", message);
    }

    static String join(String title, String body) {
        return title == null ? body : title.strip() + "\n" + body;
    }

    private static View view(ResultSet r, Member me) throws SQLException {
        var author = r.getString("author_id");
        return new View(r.getString("id"), Space.valueOf(r.getString("space")), r.getString("topic"), r.getString("title"), r.getString("body"), Times.iso(r.getLong("created_at")),
                author == null ? null : new Author(author, r.getString("author_name"), r.getBoolean("author_moderator")), me.id().equals(author), r.getBoolean("urgent"), r.getBoolean("dose"), r.getInt("answers"));
    }
}
