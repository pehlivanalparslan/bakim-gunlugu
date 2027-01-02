package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class SessionController {
    /** me: giriş yapan kişi ve izinleri; istemci paylaşılmayan bölümü göstermez. communityUrl: ayrı topluluk sunucusunun adresi; kapalıysa yoktur.
     *  screen: bu cihaz eşlenmiş bir televizyon veya gece ekranıysa true, değilse yoktur.
     *  manyDiaries: hesaplar kişiseldir (PeopleController) ve her istek günlüğünü Diary-Id başlığıyla söyler. me, yalnız günlük seçildiyse vardır.
     *  O sunucuda accountExists false ise ilk hesap kurulum koduyla açılır.
     *  signIn: kullanıcı adından başka giriş yolları; hiçbiri açık değilse yoktur.
     *  consent: günlük sahibinin açık rızası isteniyorsa metnin bilgileri ve durumu. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record State(boolean personal, boolean accountExists, boolean signedIn, Person.View me, String communityUrl, Boolean screen, Consent.View consent, Boolean manyDiaries, SignIn signIn) {}

    /** Ayarı yapılmış giriş yolları. open: davetsiz hesap açılabilir. */
    record SignIn(boolean google, boolean apple, boolean email, boolean open) {}

    /** name boşsa günlük sahibi girer. */
    record Login(String name, String password) {}

    record NewAccount(String setupCode, String password) {}

    record Join(String code, String password) {}

    private final Mode mode;
    private final Account account;
    private final Members members;
    private final CurrentDiary current;
    private final People people;
    private final Sessions sessions;
    private final Screens screens;
    private final ScreenDiaries screenDiaries;
    private final Consent consent;
    private final SignInProviders providers;
    private final SignInMail mail;
    private final String communityUrl;

    SessionController(Mode mode, Account account, Members members, CurrentDiary current, People people, Sessions sessions, Screens screens, ScreenDiaries screenDiaries, Consent consent, SignInProviders providers, SignInMail mail, @Value("${community.url}") String communityUrl) {
        this.mode = mode;
        this.account = account;
        this.members = members;
        this.current = current;
        this.people = people;
        this.sessions = sessions;
        this.screens = screens;
        this.screenDiaries = screenDiaries;
        this.consent = consent;
        this.providers = providers;
        this.mail = mail;
        if (!communityUrl.isEmpty() && !communityUrl.matches("https?://\\S+")) throw new IllegalStateException("community.url http:// veya https:// ile başlamalı");
        this.communityUrl = communityUrl.isEmpty() ? null : communityUrl;
    }

    @GetMapping("/api/v1/session")
    State state(Person person, People.Account signedIn, @CookieValue(name = ScreenController.COOKIE, required = false) String screen) {
        var known = mode.personal() && screenDiaries.in(screen, screens::known).orElse(false) ? true : null;
        if (current.many()) return new State(true, people.anyone(), signedIn != null, person == null ? null : person.view(), communityUrl, known, consent.view(person != null), true, signIn());
        return new State(mode.personal(), account.exists(), person != null, person == null ? null : person.view(), communityUrl,
                known, consent.view(person != null), null, null);
    }

    @PostMapping(path = "/api/v1/account", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void create(@RequestBody NewAccount input, HttpServletRequest request, HttpServletResponse response) {
        requireOne();
        account.create(input.setupCode(), input.password());
        signIn(Members.ownerLogin(), request, response);
    }

    /** Davet edilen kişi şifresini kendisi belirler. */
    @PostMapping(path = "/api/v1/join", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void join(@RequestBody Join input, HttpServletRequest request, HttpServletResponse response) {
        requireOne();
        signIn(members.join(input.code(), input.password()), request, response);
    }

    @PostMapping(path = "/api/v1/session", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void signIn(@RequestBody Login input, HttpServletRequest request, HttpServletResponse response) {
        requirePersonal();
        if (current.many()) {
            signIn(people.signIn(input.name(), input.password()), request, response);
        } else if (members.isOwnerName(input.name())) {
            account.verify(input.password());
            signIn(Members.ownerLogin(), request, response);
        } else {
            signIn(members.verify(input.name(), input.password()), request, response);
        }
    }

    @DeleteMapping("/api/v1/session")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void signOut(HttpServletRequest request) {
        if (current.many() && request.getUserPrincipal() != null) people.signedOut(request.getUserPrincipal().getName());
        sessions.close(request);
    }

    private SignIn signIn() {
        var google = providers.has(Identities.GOOGLE);
        var apple = providers.has(Identities.APPLE);
        return google || apple || mail.ready() ? new SignIn(google, apple, mail.ready(), people.openToAll()) : null;
    }

    private void requireOne() {
        requirePersonal();
        if (current.many()) throw new ResponseStatusException(HttpStatus.CONFLICT, tr("Bu sunucuda önce kişisel hesap açılır. Uygulamayı güncelleyin veya web sayfasını kullanın"));
    }

    private void requirePersonal() {
        if (!mode.personal()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, tr("Örnek kipte giriş yoktur"));
    }

    private void signIn(String login, HttpServletRequest request, HttpServletResponse response) {
        sessions.open(login, request, response);
    }
}
