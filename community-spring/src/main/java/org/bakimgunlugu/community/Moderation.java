package org.bakimgunlugu.community;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Bildirimler, denetçi kuyruğu, kararlar ve nöbet. Her karar kimin verdiğiyle kaydedilir. */
@Component
class Moderation {
    static final Set<String> REASONS = Set.of("danger", "child", "abuse", "privacy", "sale", "spam", "other");
    /** Yazı bu kadar farklı kişi bildirince karar beklemeden gizlenir; gençlerin alanında tek bildirim yeter. */
    private static final int HIDE_AFTER = 3;
    private static final int MAX_NOTE = 500;
    private static final int MAX_REASON = 300;
    private static final Duration DUTY = Duration.ofMinutes(3);
    private static final int MAX_SUSPENSION = 3650;

    record NewReport(String reason, String note) {}

    /** postId yoksa karar yalnız kişi içindir. remove: yazıyı kaldır; değilse yazı yeniden görünür. suspendDays: 0 ise askı yok. */
    record Decision(String postId, String memberId, boolean remove, int suspendDays, String reason) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Item(String postId, String memberId, String memberName, Space space, String text, String state, boolean urgent, List<Line> reports) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Line(String reason, String note, String at) {}

    record Logged(String at, String moderator, String text) {}

    record Queue(boolean onDuty, List<Item> items, List<Logged> log) {}

    private final JdbcClient db;
    private final Clock clock;

    Moderation(JdbcClient db, Clock clock) {
        this.db = db;
        this.clock = clock;
    }

    // Bildirme

    @Transactional
    void reportPost(Member me, Posts.View post, UUID id, NewReport input) {
        check(input);
        if (post.mine()) throw Refusal.invalid("own", "Kendi yazınızı bildiremezsiniz, silebilirsiniz");
        add(id.toString(), post.id(), post.author() == null ? null : post.author().id(), me.id(), post.space(), input.reason(), input.note(), Posts.join(post.title(), post.body()));
        var people = db.sql("SELECT COUNT(DISTINCT reporter_id) FROM report WHERE post_id = :post AND decided_at IS NULL AND reason NOT IN ('urgent', 'appeal')").param("post", post.id()).query(Integer.class).single();
        if (people >= (post.space() == Space.YOUTH ? 1 : HIDE_AFTER)) db.sql("UPDATE post SET state = 'hidden' WHERE id = :id AND state = 'visible'").param("id", post.id()).update();
    }

    /** Toplantıdaki davranış gibi, yazıya bağlı olmayan bildirim. */
    void reportMember(Member me, Member other, UUID id, NewReport input) {
        check(input);
        var now = clock.instant();
        if (other.id().equals(me.id()) || !me.moderator() && !other.moderator() && me.space(null, now) != other.space(null, now)) throw Refusal.missing();
        add(id.toString(), null, other.id(), me.id(), me.space(null, now), input.reason(), input.note(), null);
    }

    /** Acil belirti içeren yazı, kimse bildirmese de denetçinin önüne ilk sırada gelir. */
    void flagUrgent(String post, String author, Space space, String text) {
        add(UUID.randomUUID().toString(), post, author, null, space, "urgent", null, text);
    }

    @Transactional
    void appeal(Member me, UUID post, String note) {
        if (note == null || note.isBlank() || note.length() > MAX_NOTE) throw Refusal.invalid("length", "İtirazınızı 1 ile 500 karakter arasında yazın");
        record Row(String space, String title, String body) {}
        var row = db.sql("SELECT space, title, body FROM post WHERE id = :id AND author_id = :me AND state = 'removed' AND NOT EXISTS (SELECT 1 FROM report r WHERE r.post_id = post.id AND r.reason = 'appeal')")
                .param("id", post.toString()).param("me", me.id()).query(Row.class).optional().orElseThrow(Refusal::missing);
        add(UUID.randomUUID().toString(), post.toString(), me.id(), me.id(), Space.valueOf(row.space()), "appeal", note.strip(), Posts.join(row.title(), row.body()));
    }

    private void add(String id, String post, String member, String reporter, Space space, String reason, String note, String copy) {
        if (reporter != null && post != null && !"appeal".equals(reason) && db.sql("SELECT COUNT(*) FROM report WHERE post_id = :post AND reporter_id = :reporter AND decided_at IS NULL")
                .param("post", post).param("reporter", reporter).query(Integer.class).single() > 0) return;
        db.sql("INSERT INTO report (id, post_id, member_id, reporter_id, space, reason, note, copy, created_at) VALUES (:id, :post, :member, :reporter, :space, :reason, :note, :copy, :now) ON CONFLICT DO NOTHING")
                .param("id", id).param("post", post).param("member", member).param("reporter", reporter).param("space", space.name()).param("reason", reason)
                .param("note", note == null || note.isBlank() ? null : note.strip()).param("copy", copy).param("now", clock.millis()).update();
    }

    private static void check(NewReport input) {
        if (input.reason() == null || !REASONS.contains(input.reason())) throw Refusal.invalid("reason", "Bildirme nedenini seçin");
        if (input.note() != null && input.note().length() > MAX_NOTE) throw Refusal.invalid("length", "Açıklama en çok 500 karakter olabilir");
    }

    // Denetim

    /** Sıra: acil, çocuk güvenliği ve tehlike, sonra en eski. Bildirenin adı gösterilmez. */
    Queue queue(Member me) {
        me.requireModerator();
        record Row(String key, Item item, Line line) {}
        var rows = db.sql("SELECT r.*, m.name AS member_name, p.state AS post_state FROM report r LEFT JOIN member m ON m.id = r.member_id LEFT JOIN post p ON p.id = r.post_id WHERE r.decided_at IS NULL "
                        + "ORDER BY CASE r.reason WHEN 'urgent' THEN 0 WHEN 'child' THEN 1 WHEN 'danger' THEN 1 ELSE 2 END, r.created_at")
                .query((r, n) -> new Row(r.getString("post_id") == null ? "m" + r.getString("member_id") : r.getString("post_id"), item(r), new Line(r.getString("reason"), r.getString("note"), Times.iso(r.getLong("created_at"))))).list();
        var items = new LinkedHashMap<String, Item>();
        for (var row : rows) items.computeIfAbsent(row.key(), k -> row.item()).reports().add(row.line());
        var log = db.sql("SELECT at, moderator, text FROM decision ORDER BY at DESC LIMIT 50").query((r, n) -> new Logged(Times.iso(r.getLong(1)), r.getString(2), r.getString(3))).list();
        return new Queue(isOnDuty(me), List.copyOf(items.values()), log);
    }

    private static Item item(ResultSet r) throws SQLException {
        return new Item(r.getString("post_id"), r.getString("member_id"), r.getString("member_name"), Space.valueOf(r.getString("space")), r.getString("copy"),
                r.getString("post_id") == null ? null : r.getString("post_state") == null ? "deleted" : r.getString("post_state"), "urgent".equals(r.getString("reason")), new ArrayList<>());
    }

    @Transactional
    void decide(Member me, Decision input) {
        me.requireModerator();
        var now = clock.millis();
        var acts = input.remove() || input.suspendDays() > 0;
        if (acts && (input.reason() == null || input.reason().isBlank() || input.reason().length() > MAX_REASON)) throw Refusal.invalid("reason", "Nedeni 1 ile 300 karakter arasında yazın; kişi bunu görür");
        if (input.suspendDays() < 0 || input.suspendDays() > MAX_SUSPENSION) throw Refusal.invalid("days", "Askı 0 ile 3650 gün arasında olmalı");
        if (input.postId() == null && input.memberId() == null) throw Refusal.missing();
        var reason = acts ? input.reason().strip() : null;
        var member = input.memberId();
        if (input.postId() != null) {
            // Yazarı istemci değil, kayıt söyler.
            member = db.sql("SELECT author_id FROM post WHERE id = :id AND author_id IS NOT NULL UNION SELECT member_id FROM report WHERE post_id = :id AND member_id IS NOT NULL").param("id", input.postId())
                    .query(String.class).list().stream().findFirst().orElse(null);
            if (input.remove()) db.sql("UPDATE post SET state = 'removed', reason = :reason, decided_at = :now WHERE id = :id").param("reason", reason).param("now", now).param("id", input.postId()).update();
            else db.sql("UPDATE post SET state = 'visible', reason = NULL, decided_at = NULL WHERE id = :id").param("id", input.postId()).update();
        }
        var name = member == null ? null : db.sql("SELECT name FROM member WHERE id = :id").param("id", member).query(String.class).optional().orElse(null);
        if (input.suspendDays() > 0) {
            var done = db.sql("UPDATE member SET suspended_until = :until, suspended_reason = :reason WHERE id = :id AND moderator = 0")
                    .param("until", now + Duration.ofDays(input.suspendDays()).toMillis()).param("reason", reason).param("id", member).update();
            if (done == 0) throw new Refusal(HttpStatus.CONFLICT, "cannot-suspend", "Bu kişi askıya alınamaz: ayrılmış veya denetçi");
        }
        db.sql("UPDATE report SET decided_at = :now WHERE decided_at IS NULL AND ((post_id = :post) OR (post_id IS NULL AND :post = '' AND member_id = :member))")
                .param("now", now).param("post", input.postId() == null ? "" : input.postId()).param("member", input.memberId()).update();
        var who = name == null ? "Ayrılan üye" : name;
        log(me, (input.postId() == null ? who + " hakkındaki bildirim incelendi" : input.remove() ? who + " adlı üyenin yazısı kaldırıldı" : who + " adlı üyenin yazısı görünür bırakıldı")
                + (input.suspendDays() > 0 ? ", " + input.suspendDays() + " gün askıya alındı" : "") + (reason == null ? "." : ". Neden: " + reason));
    }

    void log(Member me, String text) {
        db.sql("INSERT INTO decision (id, at, moderator, text) VALUES (:id, :at, :moderator, :text)").param("id", UUID.randomUUID().toString()).param("at", clock.millis()).param("moderator", me.name()).param("text", text).update();
    }

    // Nöbet

    void setDuty(Member me, boolean on) {
        me.requireModerator();
        if (on) db.sql("INSERT INTO duty (member_id, seen_at) VALUES (:id, :now) ON CONFLICT (member_id) DO UPDATE SET seen_at = excluded.seen_at").param("id", me.id()).param("now", clock.millis()).update();
        else db.sql("DELETE FROM duty WHERE member_id = :id").param("id", me.id()).update();
    }

    /** Nöbetteki denetçinin ekranı açık kaldıkça nöbet sürer; süre dolduysa yeniden başlatması gerekir. */
    void seen(Member me) {
        if (me.moderator()) db.sql("UPDATE duty SET seen_at = :now WHERE member_id = :id AND seen_at > :limit").param("now", clock.millis()).param("id", me.id()).param("limit", clock.millis() - DUTY.toMillis()).update();
    }

    boolean onDuty() {
        return db.sql("SELECT COUNT(*) FROM duty WHERE seen_at > :limit").param("limit", clock.millis() - DUTY.toMillis()).query(Integer.class).single() > 0;
    }

    private boolean isOnDuty(Member me) {
        return db.sql("SELECT COUNT(*) FROM duty WHERE member_id = :id AND seen_at > :limit").param("id", me.id()).param("limit", clock.millis() - DUTY.toMillis()).query(Integer.class).single() > 0;
    }
}
