package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.Objects;
import org.bakimgunlugu.People.Account;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Birden çok günlüklü sunucuda hesap, günlükler ve davetler. Bu adresler hiçbir kaydı vermez. */
@RestController
@ConditionalOnBooleanProperty("diary.many")
class PeopleController {
    private static final int MAX_OWN = 10;

    record Recovery(String login, String recoveryCode, String password) {}

    record PasswordChange(String oldPassword, String password) {}

    record RecoveryCode(String recoveryCode) {}

    record Code(String code) {}

    record PersonName(String name) {}

    record FamilyNote(String note) {}

    /** person: günlüğün kime ait olduğu. role: bu günlükteki rolü. */
    record DiaryView(String id, String person, String role, boolean owner) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record AccountView(String login, String name, boolean mayCreate, boolean operator, List<DiaryView> diaries) {}

    /** newFamily: kod yeni bir ailenin hesabı içindir. Değilse kimin günlüğüne, hangi adla davet edildiği. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record InviteView(boolean newFamily, String person, String name, String validUntil) {}

    private final People people;
    private final Diaries diaries;
    private final Members members;
    private final Sessions sessions;

    PeopleController(People people, Diaries diaries, Members members, Sessions sessions) {
        this.people = people;
        this.diaries = diaries;
        this.members = members;
        this.sessions = sessions;
    }

    // Oturum istemeyenler (Security)

    @PostMapping(path = "/api/v1/people", consumes = MediaType.APPLICATION_JSON_VALUE)
    RecoveryCode signUp(@RequestBody People.SignUp input, HttpServletRequest request, HttpServletResponse response) {
        return entered(people.signUp(input), request, response);
    }

    @PostMapping(path = "/api/v1/people/recovery", consumes = MediaType.APPLICATION_JSON_VALUE)
    RecoveryCode recover(@RequestBody Recovery input, HttpServletRequest request, HttpServletResponse response) {
        return entered(people.recover(input.login(), input.recoveryCode(), input.password()), request, response);
    }

    /** Kodu alan kişi, hesap açmadan önce neye davet edildiğini görür. Kod adreste değil gövdededir ki sunucu günlüklerine yazılmasın. */
    @PostMapping(path = "/api/v1/people/invite", consumes = MediaType.APPLICATION_JSON_VALUE)
    InviteView look(@RequestBody Code input) {
        var invite = people.invite(input.code()).orElseThrow(People::wrongCode);
        if (invite.diary() == null) return new InviteView(true, null, null, invite.validUntil());
        var name = diaries.in(invite.diary(), () -> members.invited(input.code())).orElseThrow(People::wrongCode);
        return new InviteView(false, diaries.name(invite.diary()), name, invite.validUntil());
    }

    // Girişi olan kişi

    @GetMapping("/api/v1/account")
    AccountView account(Account person) {
        return new AccountView(person.login(), person.name(), person.mayCreate(), person.operator(), diaries(person));
    }

    @PutMapping(path = "/api/v1/account/password", consumes = MediaType.APPLICATION_JSON_VALUE)
    RecoveryCode changePassword(Account person, @RequestBody PasswordChange input, HttpServletRequest request, HttpServletResponse response) {
        return entered(people.changePassword(person, input.oldPassword(), input.password()), request, response);
    }

    /** Kişinin kendisi veya bakım verdiği kişi için boş bir günlük. */
    @PostMapping(path = "/api/v1/account/diaries", consumes = MediaType.APPLICATION_JSON_VALUE)
    DiaryView create(Account person, @RequestBody PersonName input) {
        if (!person.mayCreate()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, tr("Hesabınız bir günlüğe katılmak için açıldı. Kendi günlüğünüzü kurmak için ayrı bir davet gerekir"));
        var name = People.checkedName(input.name());
        if (people.memberships(person).stream().filter(m -> m.member().equals(Person.OWNER)).count() >= MAX_OWN) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, tr("En çok {0} günlük kurulabilir", MAX_OWN));
        }
        var id = diaries.create();
        diaries.rename(id, name);
        diaries.run(id, () -> members.nameOwner(person.name()));
        people.join(person, id, Person.OWNER);
        return view(new People.Membership(id, Person.OWNER));
    }

    /** Hesabı olan kişi, davet edildiği günlüğe katılır. */
    @PostMapping(path = "/api/v1/account/join", consumes = MediaType.APPLICATION_JSON_VALUE)
    DiaryView join(Account person, @RequestBody Code input) {
        var diary = people.invite(input.code()).map(People.Invite::diary).orElseThrow(People::wrongCode);
        var already = people.memberships(person).stream().filter(m -> m.diary().equals(diary)).anyMatch(m -> diaries.in(diary, () -> members.active(m.member())).isPresent());
        if (already) throw new ResponseStatusException(HttpStatus.CONFLICT, tr("Bu günlüğe zaten katıldınız"));
        var member = diaries.in(diary, () -> members.accept(input.code()));
        people.join(person, diary, member);
        people.used(input.code());
        return view(new People.Membership(diary, member));
    }

    @PutMapping(path = "/api/v1/account/diaries/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void rename(Account person, @PathVariable("id") String id, @RequestBody PersonName input) {
        if (people.memberships(person).stream().noneMatch(m -> m.diary().equals(id) && m.member().equals(Person.OWNER))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, tr("Günlük yok"));
        }
        diaries.rename(id, People.checkedName(input.name()));
    }

    @GetMapping("/api/v1/account/family-invites")
    List<People.FamilyInvite> familyInvites(Account person) {
        return people.familyInvites(person);
    }

    @PostMapping(path = "/api/v1/account/family-invites", consumes = MediaType.APPLICATION_JSON_VALUE)
    People.InviteCode inviteFamily(Account person, @RequestBody FamilyNote input) {
        return people.inviteFamily(person, input.note());
    }

    @DeleteMapping("/api/v1/account/family-invites/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void cancelFamilyInvite(Account person, @PathVariable("id") String id) {
        people.cancelFamilyInvite(person, id);
    }

    private RecoveryCode entered(People.Created created, HttpServletRequest request, HttpServletResponse response) {
        sessions.open(created.session(), request, response);
        return new RecoveryCode(created.recoveryCode());
    }

    /** Erişimi biten günlük listede görünmez. */
    private List<DiaryView> diaries(Account person) {
        return people.memberships(person).stream().map(this::view).filter(Objects::nonNull).toList();
    }

    private DiaryView view(People.Membership membership) {
        return diaries.in(membership.diary(), () -> members.active(membership.member()))
                .map(p -> new DiaryView(membership.diary(), diaries.name(membership.diary()), p.view().roleName(), p.isOwner())).orElse(null);
    }
}
