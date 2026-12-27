package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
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
     *  consent: günlük sahibinin açık rızası isteniyorsa metnin bilgileri ve durumu. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record State(boolean personal, boolean accountExists, boolean signedIn, Person.View me, String communityUrl, Boolean screen, Consent.View consent) {}

    /** name boşsa günlük sahibi girer. */
    record Login(String name, String password) {}

    record NewAccount(String setupCode, String password) {}

    record Join(String code, String password) {}

    private final Mode mode;
    private final Account account;
    private final Members members;
    private final Screens screens;
    private final Consent consent;
    private final String communityUrl;
    private final HttpSessionSecurityContextRepository sessions = new HttpSessionSecurityContextRepository();

    SessionController(Mode mode, Account account, Members members, Screens screens, Consent consent, @Value("${community.url}") String communityUrl) {
        this.mode = mode;
        this.account = account;
        this.members = members;
        this.screens = screens;
        this.consent = consent;
        if (!communityUrl.isEmpty() && !communityUrl.matches("https?://\\S+")) throw new IllegalStateException("community.url http:// veya https:// ile başlamalı");
        this.communityUrl = communityUrl.isEmpty() ? null : communityUrl;
    }

    @GetMapping("/api/v1/session")
    State state(Person person, @CookieValue(name = ScreenController.COOKIE, required = false) String screen) {
        return new State(mode.personal(), account.exists(), person != null, person == null ? null : person.view(), communityUrl,
                mode.personal() && screens.known(screen) ? true : null, consent.view(person != null));
    }

    @PostMapping(path = "/api/v1/account", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void create(@RequestBody NewAccount input, HttpServletRequest request, HttpServletResponse response) {
        requirePersonal();
        account.create(input.setupCode(), input.password());
        signIn(Members.ownerLogin(), request, response);
    }

    /** Davet edilen kişi şifresini kendisi belirler. */
    @PostMapping(path = "/api/v1/join", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void join(@RequestBody Join input, HttpServletRequest request, HttpServletResponse response) {
        requirePersonal();
        signIn(members.join(input.code(), input.password()), request, response);
    }

    @PostMapping(path = "/api/v1/session", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void signIn(@RequestBody Login input, HttpServletRequest request, HttpServletResponse response) {
        requirePersonal();
        if (members.isOwnerName(input.name())) {
            account.verify(input.password());
            signIn(Members.ownerLogin(), request, response);
        } else {
            signIn(members.verify(input.name(), input.password()), request, response);
        }
    }

    @DeleteMapping("/api/v1/session")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void signOut(HttpServletRequest request) {
        SecurityContextHolder.clearContext();
        var session = request.getSession(false);
        if (session != null) session.invalidate();
    }

    private void requirePersonal() {
        if (!mode.personal()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, tr("Örnek kipte giriş yoktur"));
    }

    /** Girişten önceki oturum kimliği geçersiz olur. */
    private void signIn(String login, HttpServletRequest request, HttpServletResponse response) {
        if (request.getSession(false) != null) request.changeSessionId();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(login, null, AuthorityUtils.NO_AUTHORITIES));
        SecurityContextHolder.setContext(context);
        sessions.saveContext(context, request, response);
    }
}
