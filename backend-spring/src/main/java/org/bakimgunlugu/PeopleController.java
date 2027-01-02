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

    record Password(String password) {}

    record PersonName(String name) {}

    record FamilyNote(String note) {}

    /** person: günlüğün kime ait olduğu. role: bu günlükteki rolü. */
    record DiaryView(String id, String person, String role, boolean owner) {}

    /** login: kullanıcı adı yoksa e-posta, o da yoksa kişinin adı. password: şifresi var. signIns: bağlı Google, Apple ve e-posta. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record AccountView(String login, String name, boolean mayCreate, boolean operator, List<DiaryView> diaries, boolean password, List<Identities.Way> signIns) {}

    /** newFamily: kod yeni bir ailenin hesabı içindir. owner: sunucuya taşınan günlüğün sahibi içindir. Değilse kimin günlüğüne, hangi adla davet edildiği. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record InviteView(boolean newFamily, Boolean owner, String person, String name, String validUntil) {}

    private final People people;
    private final Diaries diaries;
    private final Members members;
    private final Sessions sessions;
    private final Plans plans;
    private final Identities identities;
    private final SignInProviders providers;

    PeopleController(People people, Diaries diaries, Members members, Sessions sessions, Plans plans, Identities identities, SignInProviders providers) {
        this.people = people;
        this.diaries = diaries;
        this.members = members;
        this.sessions = sessions;
        this.plans = plans;
        this.identities = identities;
        this.providers = providers;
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
        if (invite.diary() == null) return new InviteView(true, null, null, null, invite.validUntil());
        if (invite.owner()) return new InviteView(false, true, diaries.name(invite.diary()), null, invite.validUntil());
        var name = diaries.in(invite.diary(), () -> members.invited(input.code())).orElseThrow(People::wrongCode);
        return new InviteView(false, null, diaries.name(invite.diary()), name, invite.validUntil());
    }

    // Girişi olan kişi

    @GetMapping("/api/v1/account")
    AccountView account(Account person) {
        var ways = identities.of(person.id());
        var login = !person.login().isEmpty() ? person.login() : ways.stream().map(Identities.Way::email).filter(Objects::nonNull).findFirst().orElse(person.name());
        return new AccountView(login, person.name(), person.mayCreate(), person.operator(), diaries(person), people.hasPassword(person), ways);
    }

    @PutMapping(path = "/api/v1/account/password", consumes = MediaType.APPLICATION_JSON_VALUE)
    RecoveryCode changePassword(Account person, @RequestBody PasswordChange input, HttpServletRequest request, HttpServletResponse response) {
        if (input.oldPassword() != null) return entered(people.changePassword(person, input.oldPassword(), input.password()), request, response);
        sessions.requireConfirmed(request, person.id());
        return entered(people.firstPassword(person, input.password()), request, response);
    }

    /** Kişinin kendisi veya bakım verdiği kişi için boş bir günlük. */
    @PostMapping(path = "/api/v1/account/diaries", consumes = MediaType.APPLICATION_JSON_VALUE)
    DiaryView create(Account person, @RequestBody PersonName input) {
        if (!person.mayCreate()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, tr("Hesabınız bir günlüğe katılmak için açıldı. Kendi günlüğünüzü kurmak için ayrı bir davet gerekir"));
        var name = People.checkedName(input.name());
        var owned = (int) people.memberships(person).stream().filter(m -> m.member().equals(Person.OWNER)).count();
        plans.requireDiary(person.id(), owned);
        if (owned >= MAX_OWN) {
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
        var invite = people.invite(input.code()).filter(i -> i.diary() != null).orElseThrow(People::wrongCode);
        var diary = invite.diary();
        var already = people.memberships(person).stream().filter(m -> m.diary().equals(diary)).anyMatch(m -> diaries.in(diary, () -> members.active(m.member())).isPresent());
        if (already) throw new ResponseStatusException(HttpStatus.CONFLICT, tr("Bu günlüğe zaten katıldınız"));
        if (invite.owner()) {
            if (!people.take(input.code())) throw People.wrongCode();
            people.join(person, diary, Person.OWNER);
            return view(new People.Membership(diary, Person.OWNER));
        }
        var member = diaries.in(diary, () -> members.accept(input.code()));
        people.join(person, diary, member);
        people.used(input.code());
        return view(new People.Membership(diary, member));
    }

    @PutMapping(path = "/api/v1/account/diaries/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void rename(Account person, @PathVariable("id") String id, @RequestBody PersonName input) {
        own(person, id);
        diaries.rename(id, People.checkedName(input.name()));
    }

    /** Günlüğü herkes için ve geri dönüşsüz siler. */
    @PostMapping(path = "/api/v1/account/diaries/{id}/deletion", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(Account person, @PathVariable("id") String id, @RequestBody Password input, HttpServletRequest request) {
        own(person, id);
        confirm(person, input, request);
        diaries.delete(id);
    }

    /** Üye ayrılır; günlük ötekilerle sürer. */
    @PostMapping("/api/v1/account/diaries/{id}/leave")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void leave(Account person, @PathVariable("id") String id) {
        var membership = membership(person, id);
        if (membership.member().equals(Person.OWNER)) throw new ResponseStatusException(HttpStatus.CONFLICT, tr("Günlüğün sahibi ayrılamaz; günlüğü silebilir"));
        leave(person, membership);
    }

    /** Hesabı ve sahibi olduğu günlükleri siler, ötekilerden ayrılır. */
    @PostMapping(path = "/api/v1/account/deletion", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteAccount(Account person, @RequestBody Password input, HttpServletRequest request) {
        confirm(person, input, request);
        // Günlüklerden önce denetlenir: silinemeyecek hesabın günlükleri gitmesin.
        people.requireDeletable(person);
        for (var membership : people.memberships(person)) {
            if (membership.member().equals(Person.OWNER)) diaries.delete(membership.diary());
            else leave(person, membership);
        }
        var secrets = providers.secrets(identities, person.id(), Identities.PROVIDERS);
        people.delete(person);
        providers.revoke(secrets);
        sessions.close(request);
    }

    /** Şifresi olmayan kişi önce /account/confirm ile Google veya Apple hesabıyla doğrulanır. */
    private void confirm(Account person, Password input, HttpServletRequest request) {
        if (input.password() == null) sessions.requireConfirmed(request, person.id());
        else people.confirm(person, input.password());
    }

    private void leave(Account person, People.Membership membership) {
        diaries.run(membership.diary(), () -> members.leave(membership.member()));
        people.leave(person, membership.diary());
    }

    private People.Membership membership(Account person, String diary) {
        return people.memberships(person).stream().filter(m -> m.diary().equals(diary)).findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, tr("Günlük yok")));
    }

    /** Günlüğün var olup olmadığı, sahibi olmayana söylenmez. */
    private void own(Account person, String diary) {
        if (!membership(person, diary).member().equals(Person.OWNER)) throw new ResponseStatusException(HttpStatus.NOT_FOUND, tr("Günlük yok"));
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
