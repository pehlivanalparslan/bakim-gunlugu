package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;
import static org.bakimgunlugu.Texts.trOf;

import java.time.Clock;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Günlüğün paylaşıldığı kişiler, önizleme ve erişim geçmişi. */
@RestController
@RequestMapping("/api/v1/members")
class MembersController {
    record MembersView(String now, String ownerName, List<Role.Info> roles, List<Permission.Info> permissions, List<Members.View> members) {}

    record Line(boolean shared, String title, String answer, String text) {}

    record Preview(String text, List<Line> lines) {}

    record LogView(int days, List<AccessLog.Line> lines) {}

    record OwnerName(String name) {}

    private final Members members;
    private final AccessLog log;
    private final Diary diary;
    private final Glucose glucose;
    private final CurrentDiary current;
    private final People people;
    private final Mode mode;
    private final Clock clock;

    MembersController(Members members, AccessLog log, Diary diary, Glucose glucose, CurrentDiary current, People people, Mode mode, Clock clock) {
        this.members = members;
        this.log = log;
        this.diary = diary;
        this.glucose = glucose;
        this.current = current;
        this.people = people;
        this.mode = mode;
        this.clock = clock;
    }

    @GetMapping
    MembersView view(Person person) {
        requirePersonal();
        // Kişi kendisinde olmayan izni veremeyeceği için seçenek olarak da görmez.
        return new MembersView(CareRules.iso(clock.instant().truncatedTo(ChronoUnit.SECONDS)), members.owner().name(), Stream.of(Role.values()).map(Role::info).toList(),
                Stream.of(Permission.values()).filter(p -> person.isOwner() || person.may(p) && p != Permission.SHARING).map(Permission::info).toList(), members.list(person));
    }

    @PutMapping(path = "/{id:[0-9a-fA-F-]{36}}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void save(Person person, @PathVariable("id") UUID id, @RequestBody Members.Input input) {
        requirePersonal();
        members.save(person, id, input);
    }

    @PostMapping("/{id}/invite")
    Members.Invite invite(Person person, @PathVariable("id") UUID id) {
        requirePersonal();
        var invite = members.invite(person, id);
        if (current.many()) people.rememberInvite(current.id(), invite);
        return invite;
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void withdraw(Person person, @PathVariable("id") UUID id) {
        requirePersonal();
        members.withdraw(person, id);
    }

    /** Yalnız günlük sahibi (AccessRules'ta yazmayan adres). */
    @PutMapping(path = "/owner", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void nameOwner(@RequestBody OwnerName input) {
        requirePersonal();
        members.nameOwner(input.name());
    }

    @GetMapping("/log")
    LogView accessLog() {
        requirePersonal();
        return new LogView(AccessLog.KEEP_DAYS, log.latest());
    }

    /** Kaydetmeden önce, bu izinlerle kişinin şu anda ne göreceği. Hiçbir şey saklamaz. */
    @PostMapping(path = "/preview", consumes = MediaType.APPLICATION_JSON_VALUE)
    Preview preview(Person person, @RequestBody Members.Input input) {
        requirePersonal();
        var now = clock.instant();
        members.check(person, input, now);
        var viewer = new Person("", input.name().strip(), input.role(), Set.copyOf(input.permissions()), CareRules.iso(input.until().toInstant()));
        var day = now.atOffset(CareRules.TURKEY).toLocalDate();
        var events = Stream.concat(CareRules.eventsOf(diary.events(), day).stream(), glucose.eventsOf(day).stream()).toList();
        var lines = new ArrayList<Line>();
        for (var p : Permission.values()) {
            var shared = viewer.may(p);
            var today = !shared ? "" : switch (p) {
                case GLUCOSE -> tr(". Şu an {0} ölçüm", count(events, "sensor", "fingerstick"));
                case INSULIN -> tr(". Şu an {0} kayıt", count(events, "insulin"));
                case MEALS -> tr(". Şu an {0} öğün", count(events, "meal"));
                default -> "";
            };
            lines.add(new Line(shared, trOf(p.title), p.action ? shared ? tr("yapabilir") : tr("yapamaz") : shared ? tr("görür") : tr("görmez"), trOf(p.description) + today));
        }
        return new Preview(tr("{0}, {1} zamanına kadar yalnız aşağıda işaretli olanlara erişir. Süre dolunca veya siz bitirince ilk isteğinde erişimi kesilir; daha önce gördüğü, yazdırdığı veya ekran görüntüsünü aldığı bilgi geri alınamaz.", viewer.name(), DateTimeFormatter.ofPattern("d MMMM yyyy HH:mm", Texts.locale()).format(input.until().atZoneSameInstant(CareRules.TURKEY))), lines);
    }

    private static long count(List<Model.Event> events, String... types) {
        return events.stream().filter(e -> List.of(types).contains(e.type())).count();
    }

    private void requirePersonal() {
        if (!mode.personal()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, tr("Örnek kipte giriş ve ayrı hesap yoktur"));
    }
}
