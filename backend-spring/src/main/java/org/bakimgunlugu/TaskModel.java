package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;
import static org.bakimgunlugu.Texts.trKey;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** "Kim ilgileniyor?" bakım devrinin tipleri (contract/openapi.yaml). Boş alanlar yazılmaz; bilinmeyen miktar sıfır olmaz. */
final class TaskModel {
    static final Map<String, String> KINDS = Map.of("insulin", trKey("İnsülin"), "glucose", trKey("Şeker ölçümü"), "meal", trKey("Öğün"), "other", trKey("Diğer"), "longInsulin", trKey("Uzun etkili insülin"));
    private static final List<String> OUTCOMES = List.of("done", "partial", "notDone");
    private static final int MAX_TITLE = 80, MAX_NOTE = 300;
    private static final Duration REPORT_BACK = Duration.ofHours(24);
    /** Telefonun saati biraz ileri olabilir. */
    private static final Duration CLOCK_DIFFERENCE = Duration.ofMinutes(2);

    private TaskModel() {}

    static boolean isInsulin(String kind) {
        return "insulin".equals(kind) || "longInsulin".equals(kind);
    }

    /** Görevin günlükte karşılığı olan insülin türü. Uzun etkili doz, hızlı etkili dozla eşleşmez ve etkisi süren insülin sayılmaz. */
    static String delivery(String kind) {
        return "longInsulin".equals(kind) ? CareRules.LONG_ACTING : "bolus";
    }

    record Who(String id, String name) {}

    /** audience: görevi görecek kişilerin kimlikleri. Görevi oluşturan ve günlük sahibi her zaman görür. */
    record Input(String kind, String title, String note, OffsetDateTime dueAt, BigDecimal plannedUnits, List<String> audience) {
        void check(Instant now) {
            CareInput.require(kind != null && KINDS.containsKey(kind), tr("Görev türü insulin, longInsulin, glucose, meal veya other olmalı"));
            CareInput.require(title != null && !title.isBlank() && title.strip().length() <= MAX_TITLE, tr("Görev adı 1 ile 80 karakter arasında olmalı"));
            checkNote(note);
            CareInput.require(dueAt == null || dueAt.toInstant().isAfter(now.minus(Duration.ofDays(1))) && dueAt.toInstant().isBefore(now.plus(Duration.ofDays(31))),
                    tr("Görev zamanı en çok 31 gün sonrası olabilir"));
            CareInput.require(plannedUnits == null || isInsulin(kind) && CareInput.between(plannedUnits, "0.01", "100", 2),
                    tr("Miktar yalnız insülin görevinde, 0,01 ile 100 ünite arasında, en çok iki ondalıklı olmalı"));
            CareInput.require(audience != null, tr("Görevi kimlerin göreceği gerekli"));
        }
    }

    /**
     * Bir işlem. action: take, release, report, cancel, link (cihaz veya günlük kaydıyla eşleştir), unlink, record (günlüğe elle ekle).
     * version, kişinin ekranında gördüğü sürümdür; arada başkası işlem yaptıysa istek geri çevrilir.
     * replace: başkasındaki görevi bilerek devralır. separate: yakındaki kaydın başka bir doz olduğunu onaylar.
     */
    record ActionInput(String action, Integer version, String note, String outcome, OffsetDateTime givenAt, BigDecimal units, String reason, String eventId,
            Boolean replace, Boolean separate) {
        void check(String kind, Instant now) {
            CareInput.require(action != null && version != null, tr("İşlem ve sürüm gerekli"));
            checkNote(note);
            checkNote(reason);
            if (!"report".equals(action)) return;
            CareInput.require(outcome != null && OUTCOMES.contains(outcome), tr("Sonuç done, partial veya notDone olmalı"));
            CareInput.require(units == null || isInsulin(kind) && !"notDone".equals(outcome) && CareInput.between(units, "0.01", "100", 2),
                    tr("Miktar 0,01 ile 100 ünite arasında, en çok iki ondalıklı olmalı"));
            CareInput.require(givenAt == null || !givenAt.toInstant().isAfter(now.plus(CLOCK_DIFFERENCE)) && givenAt.toInstant().isAfter(now.minus(REPORT_BACK)),
                    tr("Uygulama zamanı son 24 saat içinde olmalı"));
        }
    }

    private static void checkNote(String text) {
        CareInput.require(text == null || text.length() <= MAX_NOTE, tr("Not en çok 300 karakter olmalı"));
    }

    /** Saklanan işlem; hiçbiri sonradan değişmez, düzeltme yeni bir işlemdir. id istemcinin ürettiği istek kimliğidir. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Step(String id, String action, Who by, String at, String note, String outcome, String givenAt, BigDecimal units, String reason, String eventId,
            Boolean separate) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Task(String id, String kind, String title, String note, String dueAt, BigDecimal plannedUnits, List<String> audience, Who createdBy, String createdAt,
            List<Step> steps) {
        /** Oluşturma birinci sürümdür; her işlem bir artırır. */
        int version() {
            return steps.size() + 1;
        }

        Task with(Step step) {
            var next = new ArrayList<>(steps);
            next.add(step);
            return new Task(id, kind, title, note, dueAt, plannedUnits, audience, createdBy, createdAt, next);
        }

        boolean visibleTo(Person person) {
            return person.isOwner() || createdBy.id().equals(person.id()) || audience.contains(person.id());
        }

        /** Şu anki tek sorumlu. */
        Step taken() {
            Step holder = null;
            for (var s : steps) {
                if (s.action().equals("take") || s.action().equals("report")) holder = s;
                if (s.action().equals("release") || s.action().equals("cancel")) holder = null;
            }
            return holder;
        }

        /** Son geçerli bildirim; öncekiler geçmişte kalır. */
        Step report() {
            return steps.stream().filter(s -> s.action().equals("report")).reduce((a, b) -> b).orElse(null);
        }

        Step cancelled() {
            return steps.stream().filter(s -> s.action().equals("cancel")).findFirst().orElse(null);
        }

        /** Son bildirimden sonra kurulan ve geri alınmayan eşleşme. Düzeltme eşleşmeyi kaldırır; yeniden incelenir. */
        String linked() {
            String event = null;
            for (var s : steps) {
                if (s.action().equals("report") || s.action().equals("unlink")) event = null;
                if (s.action().equals("link") || s.action().equals("record")) event = s.eventId();
            }
            return event;
        }

        /** Günlüğe eklenirken yakındaki kaydın ayrı bir doz olduğu onaylandı. */
        boolean separateConfirmed() {
            return steps.stream().filter(s -> s.action().equals("record")).reduce((a, b) -> b).filter(s -> Boolean.TRUE.equals(s.separate())).isPresent();
        }

        boolean insulinGiven() {
            return isInsulin(kind) && report() != null && !report().outcome().equals("notDone");
        }
    }

    /** code: read, taken, reported, confirmed. state: done, waiting, review (inceleme gerekir) veya off (bu görevde yok). */
    record Stage(String code, String name, String state, String text) {}

    /** Bildirilen doza yakın, gerçekten verilmiş kayıt. device: pompa veya Loop kaydı; değilse günlüğe elle girilmiştir. */
    record Candidate(String eventId, String at, double units, String source, boolean device) {}

    record Line(String at, String person, String text) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record View(String id, int version, String kind, String title, String note, String dueAt, BigDecimal plannedUnits, String createdBy, String createdAt,
            List<String> audience, String status, String statusText, boolean late, boolean closed, List<Stage> stages, List<String> actions,
            List<Candidate> candidates, List<Line> history) {}

    record TasksView(String now, List<Who> people, List<View> tasks) {}
}
