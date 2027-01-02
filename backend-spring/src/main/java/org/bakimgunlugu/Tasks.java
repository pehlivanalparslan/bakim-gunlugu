package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;
import static org.bakimgunlugu.Texts.trKey;
import static org.bakimgunlugu.Texts.trOf;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.bakimgunlugu.Model.Event;
import org.bakimgunlugu.TaskModel.ActionInput;
import org.bakimgunlugu.TaskModel.Candidate;
import org.bakimgunlugu.TaskModel.Input;
import org.bakimgunlugu.TaskModel.Line;
import org.bakimgunlugu.TaskModel.Stage;
import org.bakimgunlugu.TaskModel.Step;
import org.bakimgunlugu.TaskModel.Task;
import org.bakimgunlugu.TaskModel.TasksView;
import org.bakimgunlugu.TaskModel.View;
import org.bakimgunlugu.TaskModel.Who;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/**
 * "Kim ilgileniyor?" Okumak, üstlenmek ve uygulandığını bildirmek ayrı durumlardır ve hiçbiri insülin toplamını değiştirmez.
 * Toplama yalnız pompanın kaydı veya kişinin günlüğe bilerek eklediği doz girer. Bildirim ile kayıt kendiliğinden eşleştirilmez.
 */
@Component
class Tasks {
    private static final String SHARED = "tasks";
    /** Bildirilen zamanın bu kadar yakınındaki verilmiş bolus, incelemeye sunulur. */
    static final Duration NEAR = Duration.ofMinutes(30);
    private static final Duration SHOW_CLOSED = Duration.ofDays(7);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("d.MM HH:mm");
    private static final Map<String, String> OUTCOMES = Map.of("done", trKey("yapıldı"), "partial", trKey("kısmen yapıldı"), "notDone", trKey("yapılmadı"));

    private final JdbcClient db;
    private final Seal seal;
    private final JsonMapper json;
    private final SharedState shared;
    private final Members members;
    private final Diary diary;
    private final Clock clock;

    Tasks(JdbcClient db, Seal seal, JsonMapper json, SharedState shared, Members members, Diary diary, Clock clock) {
        this.db = db;
        this.seal = seal;
        this.json = json;
        this.shared = shared;
        this.members = members;
        this.diary = diary;
        this.clock = clock;
    }

    TasksView view(Person person) {
        var now = now();
        var people = members.withTasks().stream().map(p -> new Who(p.id(), p.name())).toList();
        var tasks = all().stream().filter(t -> t.visibleTo(person)).map(t -> view(t, person, people, now))
                .filter(v -> !v.closed() || CareRules.instant(last(v)).isAfter(now.minus(SHOW_CLOSED)))
                .sorted(Comparator.comparing(View::closed).thenComparing(v -> v.dueAt() == null ? v.createdAt() : v.dueAt())).toList();
        return new TasksView(CareRules.iso(now), people, tasks);
    }

    private static String last(View view) {
        return view.history().getLast().at();
    }

    /** Aile akışındaki bir görev adımı; sıfırıncı adım görevin oluşturulmasıdır. */
    record Happened(String task, int step, String title, boolean insulin, String at, Who by, String text) {}

    /** Kişinin görebildiği görevlerin bütün adımları. */
    List<Happened> steps(Person person) {
        var result = new ArrayList<Happened>();
        for (var t : all()) {
            if (!t.visibleTo(person)) continue;
            var lines = history(t);
            for (var i = 0; i < lines.size(); i++) {
                result.add(new Happened(t.id(), i, t.title(), TaskModel.isInsulin(t.kind()), lines.get(i).at(), i == 0 ? t.createdBy() : t.steps().get(i - 1).by(), lines.get(i).text()));
            }
        }
        return result;
    }

    boolean visible(Person person, String id) {
        return find(id).filter(t -> t.visibleTo(person)).isPresent();
    }

    /** Aynı kimlikle yinelenen istek ikinci görev oluşturmaz. */
    void create(Person person, UUID uuid, Input input) {
        var now = now();
        input.check(now);
        var id = uuid.toString();
        shared.change(SHARED, previous -> {
            var allowed = members.withTasks().stream().map(Person::id).toList();
            if (!allowed.containsAll(input.audience())) throw conflict(tr("Seçtiğiniz kişilerden birinin erişimi bitmiş. Listeyi yenileyin"));
            var task = new Task(id, input.kind(), input.title().strip(), blank(input.note()), input.dueAt() == null ? null : CareRules.iso(input.dueAt().toInstant()),
                    input.plannedUnits(), input.audience().stream().distinct().sorted().toList(), new Who(person.id(), person.name()), CareRules.iso(now), List.of());
            var old = find(id);
            if (old.isPresent()) {
                if (same(old.get(), task)) return null;
                throw conflict(tr("Bu kimlikle başka bir görev var"));
            }
            save(task);
            return null;
        });
    }

    private static boolean same(Task a, Task b) {
        return a.kind().equals(b.kind()) && a.title().equals(b.title()) && Objects.equals(a.note(), b.note()) && Objects.equals(a.dueAt(), b.dueAt())
                && a.audience().equals(b.audience()) && a.createdBy().id().equals(b.createdBy().id()) && sameNumber(a.plannedUnits(), b.plannedUnits());
    }

    /** Okumak görevi, sürümünü ve başkasının gördüğünü değiştirmez. */
    void read(Person person, UUID uuid) {
        var task = visible(person, uuid);
        var row = "task-read/" + task.id() + "/" + person.id();
        db.sql("INSERT INTO sealed_task_read (task, person, payload) VALUES (:task, :person, :payload) ON CONFLICT (task, person) DO NOTHING")
                .param("task", task.id()).param("person", seal.id(row))
                .param("payload", seal.close(row(task.id(), seal.id(row)), json.writeValueAsBytes(new Line(CareRules.iso(now()), person.name(), "")))).update();
    }

    /**
     * İşlemler bütün sunucu kopyalarında sırayla yapılır. Yanıtı kaybolan istek aynı `request` ile yinelenirse ikinci işlem oluşmaz;
     * önce buna, sonra sürüme bakılır.
     */
    View act(Person person, UUID uuid, UUID request, ActionInput input) {
        var now = now();
        // Günlüğün kilidi veritabanınınkinden önce alınır; Diary de aynı sırayı izler, yoksa iki istek birbirini bekler.
        var done = diary.locked(() -> shared.change(SHARED, previous -> change(person, uuid, request, input, now)));
        return view(done, person, members.withTasks().stream().map(p -> new Who(p.id(), p.name())).toList(), now);
    }

    private Task change(Person person, UUID uuid, UUID request, ActionInput input, Instant now) {
        var task = visible(person, uuid);
        input.check(task.kind(), now);
        var repeated = task.steps().stream().filter(s -> s.id().equals(request.toString())).findFirst();
        if (repeated.isPresent()) {
            if (repeated.get().by().id().equals(person.id()) && repeated.get().action().equals(input.action())) return task;
            throw conflict(tr("Bu istek kimliği başka bir işlemde kullanılmış"));
        }
        if (input.version() != task.version()) throw conflict(changed(task));
        var next = task.with(step(task, person, request, input, now));
        save(next);
        return next;
    }

    private static String changed(Task task) {
        var last = task.steps().isEmpty() ? null : task.steps().getLast();
        return last == null ? tr("Görev değişmiş. Listeyi yenileyin")
                : tr("Bu sırada {0} işlem yaptı: {1}. Hiçbir şey kaydedilmedi; güncel durumu görüp yeniden karar verin", last.by().name(), text(last));
    }

    private Step step(Task task, Person person, UUID request, ActionInput input, Instant now) {
        if (!actions(task, person).contains(input.action())) throw conflict(refused(task, person, input.action()));
        String event = null;
        switch (input.action()) {
            case "take" -> {
                var holder = task.taken();
                if (holder != null && !Boolean.TRUE.equals(input.replace())) throw conflict(tr("Görevi {0} üstlenmiş. Devralmak için bunu ayrıca onaylayın", holder.by().name()));
            }
            case "report" -> {
                if (task.report() != null) CareInput.require(input.reason() != null && !input.reason().isBlank(), tr("Düzeltmenin nedeni gerekli"));
            }
            case "link" -> {
                event = input.eventId();
                var found = candidates(task).stream().anyMatch(c -> c.eventId().equals(input.eventId()));
                if (!found) throw conflict(tr("Bu kayıt artık eşleştirilemiyor. Listeyi yenileyin"));
            }
            case "record" -> event = record(task, person, request, input, now);
            default -> { }
        }
        var report = "report".equals(input.action());
        // Zaman yazılmadıysa bildirim anı; telefonun ileri saati geleceğe kayıt oluşturmaz.
        var givenAt = !report ? null : CareRules.iso(input.givenAt() == null || input.givenAt().toInstant().isAfter(now) ? now : input.givenAt().toInstant());
        return new Step(request.toString(), input.action(), new Who(person.id(), person.name()), CareRules.iso(now), blank(input.note()),
                report ? input.outcome() : null, givenAt, report ? input.units() : null, blank(input.reason()), event,
                "record".equals(input.action()) ? input.separate() : null);
    }

    /** Kişi bildirilen dozu bilerek günlüğe ekler. Yakında verilmiş bir doz varsa önce onun ayrı bir doz olduğunu onaylamalıdır. */
    private String record(Task task, Person person, UUID request, ActionInput input, Instant now) {
        var report = task.report();
        if (report.units() == null) throw conflict(tr("Bildirimde miktar yok. Önce bildirimi miktarıyla düzeltin"));
        if (!candidates(task).isEmpty() && !Boolean.TRUE.equals(input.separate())) {
            throw conflict(tr("Yakın saatte verilmiş bir doz kaydı var. Aynı dozsa eşleştirin; ayrı dozsa bunu onaylayın"));
        }
        // Pompanın yeni dozu, miktarı kesinleşene kadar aday değildir; o sırada elle eklemek çift doz yazabilir.
        if (task.kind().equals("insulin") && pendingNear(report) && !Boolean.TRUE.equals(input.separate())) {
            throw conflict(tr("Yakın saatte sonucu henüz kesinleşmemiş bir pompa dozu var. Birkaç dakika sonra yeniden bakın; ayrı dozsa bunu onaylayın"));
        }
        // Kimlik istekten gelir: yinelenen istek ikinci doz oluşturmaz.
        diary.saveEntry(request, new EntryInput("insulin", CareRules.instant(report.givenAt()).atOffset(CareRules.TURKEY), null, null, null, report.units(), TaskModel.delivery(task.kind())), now, new Who(person.id(), person.name()));
        return request.toString();
    }

    private static String refused(Task task, Person person, String action) {
        if (task.taken() != null && !task.taken().by().id().equals(person.id()) && action.equals("report")) return tr("Görevi {0} üstlenmiş. Önce devralın", task.taken().by().name());
        if (task.cancelled() != null) return tr("Görev iptal edilmiş");
        return tr("Bu işlem görevin şu anki durumunda veya sizin izinlerinizle yapılamaz");
    }

    /** Kişinin şu anda yapabileceği işlemler; istemci yalnız bunların düğmesini gösterir. */
    private List<String> actions(Task task, Person person) {
        var actions = new ArrayList<String>();
        var holder = task.taken();
        var report = task.report();
        var mine = holder != null && holder.by().id().equals(person.id());
        var manages = person.isOwner() || task.createdBy().id().equals(person.id());
        var cancelled = task.cancelled() != null;
        if (report == null) {
            if (!cancelled && !mine) actions.add("take");
            if (mine || manages && holder != null) actions.add("release");
            // İptalden önce uygulanmış olabilir; bildirim iptalden sonra da kabul edilir.
            if (holder == null || mine) actions.add("report");
            if (!cancelled && manages) actions.add("cancel");
            return actions;
        }
        if (mine || manages) actions.add("report");
        if (task.insulinGiven() && person.may(Permission.INSULIN)) {
            if (linkedEvent(task).isPresent()) {
                actions.add("unlink");
            } else {
                if (!candidates(task).isEmpty()) actions.add("link");
                if (person.may(Permission.WRITE) && report.units() != null) actions.add("record");
            }
        }
        return actions;
    }

    /** Yalnız gerçekten verilmiş, miktarı bilinen boluslar; istenen veya önerilen doz aday değildir. Başka görevle eşleşmiş kayıt da değildir. */
    private List<Candidate> candidates(Task task) {
        if (!task.insulinGiven()) return List.of();
        var at = CareRules.instant(task.report().givenAt());
        var used = all().stream().filter(t -> !t.id().equals(task.id())).map(Task::linked).filter(Objects::nonNull).collect(Collectors.toSet());
        return diary.events().stream().filter(e -> delivered(e, TaskModel.delivery(task.kind()))).filter(e -> !used.contains(e.id()))
                .filter(e -> Duration.between(at, CareRules.instant(e.effectiveAt())).abs().compareTo(NEAR) <= 0)
                .map(Tasks::candidate).sorted(Comparator.comparing(c -> Duration.between(at, CareRules.instant(c.at())).abs())).toList();
    }

    private boolean pendingNear(Step report) {
        var at = CareRules.instant(report.givenAt());
        return diary.events().stream().anyMatch(e -> "insulin".equals(e.type()) && "bolus".equals(e.delivery()) && "started".equals(e.status())
                && Duration.between(at, CareRules.instant(e.effectiveAt())).abs().compareTo(NEAR) <= 0);
    }

    private static boolean delivered(Event e, String delivery) {
        return "insulin".equals(e.type()) && delivery.equals(e.delivery()) && List.of("completed", "partial").contains(e.status()) && e.deliveredUnits() != null
                && !"conflict".equals(e.verification());
    }

    private static Candidate candidate(Event e) {
        return new Candidate(e.id(), e.effectiveAt(), e.deliveredUnits(), e.source().shown().name(), List.of("pump", "loop").contains(e.source().kind()));
    }

    /** Eşleşen kayıt sonradan silindiyse veya değiştiyse görev yeniden incelemeye döner. */
    private Optional<Candidate> linkedEvent(Task task) {
        var id = task.linked();
        return id == null ? Optional.empty() : diary.events().stream().filter(e -> e.id().equals(id) && delivered(e, TaskModel.delivery(task.kind()))).findFirst().map(Tasks::candidate);
    }

    /**
     * Doz hesabını durduran nedenler: verildiği bildirilmiş ama günlükteki hiçbir kayıtla eşleşmemiş insülin ve üstlenilip sonucu bildirilmemiş
     * insülin görevi. Kimin ne bildirdiği yazılmaz; doz hesabını gören kişi görevi görmüyor olabilir.
     */
    List<String> openInsulin(Instant now, Duration action) {
        var from = now.minus(action);
        var reasons = new ArrayList<String>();
        var tasks = all().stream().filter(t -> t.kind().equals("insulin")).toList();
        if (tasks.stream().anyMatch(t -> t.insulinGiven() && CareRules.instant(t.report().givenAt()).isAfter(from) && linkedEvent(t).isEmpty())) {
            reasons.add(tr("Bakım görevlerinde verildiği bildirilen, ama günlükte kaydı olmayan insülin var. Önce o bildirimi inceleyin."));
        }
        if (tasks.stream().anyMatch(t -> t.report() == null && t.taken() != null && CareRules.instant(t.taken().at()).isAfter(from))) {
            reasons.add(tr("Bir insülin görevi üstlenildi, sonucu henüz bildirilmedi. Doz verilmiş olabilir; önce ilgilenen kişiye sorun."));
        }
        return reasons;
    }

    /** Verildiği bildirilen, ama günlükte kaydı olmayan insülinin ve sonucu bildirilmemiş insülin görevinin zamanları. */
    List<Instant> unrecordedInsulin() {
        return all().stream().filter(t -> t.kind().equals("insulin")).flatMap(t -> {
            if (t.insulinGiven() && linkedEvent(t).isEmpty()) return Stream.of(CareRules.instant(t.report().givenAt()));
            return t.report() == null && t.taken() != null ? Stream.of(CareRules.instant(t.taken().at())) : Stream.empty();
        }).toList();
    }

    // Görünüm

    private View view(Task task, Person person, List<Who> people, Instant now) {
        var holder = task.taken();
        var report = task.report();
        var link = linkedEvent(task);
        var insulin = person.may(Permission.INSULIN);
        var candidates = insulin && link.isEmpty() ? candidates(task) : List.<Candidate>of();
        String status, text;
        if (report != null && report.outcome().equals("notDone")) {
            status = "notDone";
            text = tr("{0} yapılmadığını bildirdi", report.by().name());
        } else if (report != null && !task.insulinGiven()) {
            status = "reported";
            text = report.outcome().equals("partial") ? tr("{0} kısmen yapıldığını bildirdi", report.by().name()) : tr("{0} yapıldığını bildirdi", report.by().name());
        } else if (report != null && link.isEmpty()) {
            status = "review";
            text = report.outcome().equals("partial") ? tr("Kısmen uygulandığı bildirildi, kayıtla teyit edilmedi") : tr("Uygulandığı bildirildi, kayıtla teyit edilmedi");
        } else if (report != null) {
            status = link.get().device() ? "confirmed" : "recorded";
            text = link.get().device() ? tr("Cihaz kaydıyla teyit edildi") : tr("Günlükteki elle girilmiş kayıtla eşleşti");
        } else if (task.cancelled() != null) {
            status = "cancelled";
            text = tr("{0} iptal etti", task.cancelled().by().name());
        } else if (holder != null) {
            status = "taken";
            text = tr("{0} ilgileniyor", holder.by().name());
        } else {
            status = "waiting";
            text = tr("Henüz kimse üstlenmedi");
        }
        var stages = stages(task, holder, report, link, insulin);
        var closed = !List.of("waiting", "taken", "review").contains(status) && !stages.getLast().state().equals("review");
        var late = report == null && !closed && task.dueAt() != null && CareRules.instant(task.dueAt()).isBefore(now);
        var audience = Stream.concat(people.stream().filter(p -> task.audience().contains(p.id()) || p.id().equals(Person.OWNER)).map(Who::name),
                Stream.of(task.createdBy().name())).distinct().toList();
        return new View(task.id(), task.version(), task.kind(), task.title(), task.note(), task.dueAt(), task.plannedUnits(), task.createdBy().name(), task.createdAt(),
                audience, status, text, late, closed, stages, actions(task, person), candidates, history(task));
    }

    private List<Stage> stages(Task task, Step holder, Step report, Optional<Candidate> link, boolean insulin) {
        var readers = db.sql("SELECT person, payload FROM sealed_task_read WHERE task = :task").param("task", task.id())
                .query((r, n) -> json.readValue(seal.open(row(task.id(), r.getString("person")), r.getBytes("payload")), Line.class)).list().stream()
                .sorted(Comparator.comparing(Line::at)).map(l -> l.person() + " " + time(l.at())).collect(Collectors.joining(", "));
        var stages = new ArrayList<Stage>();
        stages.add(new Stage("read", tr("Okundu"), readers.isEmpty() ? "waiting" : "done", readers.isEmpty() ? tr("Henüz kimse açmadı") : readers));
        stages.add(new Stage("taken", tr("Üstlenildi"), holder == null ? "waiting" : "done", holder == null ? tr("Kimse üstlenmedi") : holder.by().name() + " " + time(holder.at())));
        stages.add(new Stage("reported", tr("Uygulandığı bildirildi"), report == null ? "waiting" : "done", report == null ? tr("Bildirim yok") : report.by().name() + ": " + reported(report)));
        if (!TaskModel.isInsulin(task.kind())) return stages;
        if (report != null && !task.insulinGiven()) {
            stages.add(new Stage("confirmed", tr("Cihaz teyidi"), "off", tr("Gerekmiyor")));
        } else if (link.isPresent()) {
            var c = link.get();
            var amount = insulin ? ": " + units(BigDecimal.valueOf(c.units())) + ", " + time(c.at()) : "";
            var differs = insulin && report.units() != null && report.units().compareTo(BigDecimal.valueOf(c.units())) != 0 ? tr(". Bildirilen miktardan farklı; toplama kayıttaki miktar girer") : "";
            // Cihaz kaydı elle eklenen dozdan sonra gelebilir; aynı dozsa toplam iki kez sayar.
            var twice = !c.device() && !task.separateConfirmed() && candidates(task).stream().anyMatch(Candidate::device);
            var source = c.device() ? c.source() : twice ? tr("Yakın saatte bir cihaz kaydı da var. Aynı dozsa günlükteki elle girilen kaydı silin, yoksa toplam iki kez sayar")
                    : tr("Cihaz kaydı yok, günlüğe elle girildi");
            stages.add(new Stage("confirmed", tr("Cihaz teyidi"), c.device() ? "done" : twice ? "review" : "off", source + amount + differs));
        } else {
            stages.add(new Stage("confirmed", tr("Cihaz teyidi"), report == null ? "waiting" : "review", report == null ? tr("Teyit yok") : tr("Teyit yok. Bu miktar insülin toplamına girmedi")));
        }
        return stages;
    }

    private static List<Line> history(Task task) {
        var lines = new ArrayList<Line>();
        lines.add(new Line(task.createdAt(), task.createdBy().name(), tr("görevi oluşturdu")));
        Step before = null;
        for (var s : task.steps()) {
            var correction = s.action().equals("report") && before != null;
            lines.add(new Line(s.at(), s.by().name(), (correction ? tr("bildirimi düzeltti: {0} yerine {1}", reported(before), reported(s)) : text(s))
                    + (s.reason() == null ? "" : tr(". Neden: {0}", s.reason())) + (s.note() == null ? "" : tr(". Not: {0}", s.note()))));
            if (s.action().equals("report")) before = s;
        }
        return lines;
    }

    private static String text(Step s) {
        return switch (s.action()) {
            case "take" -> tr("görevi üstlendi");
            case "release" -> tr("görevi bıraktı");
            case "report" -> tr("bildirdi: {0}", reported(s));
            case "cancel" -> tr("görevi iptal etti");
            case "link" -> tr("bildirimi kayıtla eşleştirdi");
            case "unlink" -> tr("eşleştirmeyi kaldırdı");
            case "record" -> tr("dozu günlüğe elle ekledi");
            default -> throw new IllegalStateException(s.action());
        };
    }

    private static String reported(Step report) {
        return trOf(OUTCOMES.get(report.outcome())) + (report.units() == null ? "" : ", " + units(report.units())) + (report.outcome().equals("notDone") ? "" : ", " + time(report.givenAt()));
    }

    private static String units(BigDecimal units) {
        return tr("{0} ünite", units.stripTrailingZeros().toPlainString().replace('.', ','));
    }

    private static String time(String iso) {
        return CareRules.instant(iso).atOffset(CareRules.TURKEY).format(TIME);
    }

    // Saklama

    private List<Task> all() {
        return db.sql("SELECT id, payload FROM sealed_task").query((r, n) -> open(r.getString("id"), r.getBytes("payload"))).list();
    }

    private Optional<Task> find(String id) {
        return db.sql("SELECT id, payload FROM sealed_task WHERE id = :id").param("id", id).query((r, n) -> open(id, r.getBytes("payload"))).optional();
    }

    private Task visible(Person person, UUID id) {
        return find(id.toString()).filter(t -> t.visibleTo(person)).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, tr("Görev yok")));
    }

    private void save(Task task) {
        db.sql("INSERT INTO sealed_task (id, payload) VALUES (:id, :payload) ON CONFLICT (id) DO UPDATE SET payload = excluded.payload")
                .param("id", task.id()).param("payload", seal.close("task/" + task.id(), json.writeValueAsBytes(task))).update();
    }

    private Task open(String id, byte[] sealed) {
        return json.readValue(seal.open("task/" + id, sealed), Task.class);
    }

    private static String row(String task, String person) {
        return "task-read/" + task + "/" + person;
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }

    private static boolean sameNumber(BigDecimal a, BigDecimal b) {
        return a == null || b == null ? a == b : a.compareTo(b) == 0;
    }

    private static String blank(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
