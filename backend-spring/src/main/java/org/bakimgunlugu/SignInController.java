package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import java.util.List;
import org.bakimgunlugu.People.Account;
import org.bakimgunlugu.Proofs.Proven;
import org.bakimgunlugu.Proofs.Started;
import org.bakimgunlugu.Proofs.Ticket;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Google, Apple ve e-postayla kayıt, giriş, şifre yenileme ve bu yolların hesaba bağlanması. Web ve iki telefon aynı akışı kullanır:
 * doğrulama bir bilet verir (Proofs), bilet aşağıdaki işlerden birinde kullanılır. Giriş yalnız hesabı açar, hiçbir günlüğe erişim vermez.
 */
@RestController
@ConditionalOnBooleanProperty("diary.many")
class SignInController {
    private static final Logger LOG = LoggerFactory.getLogger(SignInController.class);

    record Start(String challenge, Boolean app) {}

    record Page(String url) {}

    /** invite: hesabı olmayan kişinin davet kodu; kayıt herkese açık değilse kod onsuz gönderilmez. */
    record EmailStart(String email, String invite, String challenge) {}

    record TicketView(String ticket) {}

    record CodeEntry(String ticket, String verifier, String code) {}

    /** device: telefon, oturum bitince yeniden girebilmek için anahtar ister. */
    record Use(String ticket, String verifier, Boolean device) {
        Ticket proof() {
            return new Ticket(ticket, verifier);
        }
    }

    /** signedIn false ise hesap yoktur ve form doldurulur. account: e-postanın hesabı vardır, yeni şifre belirlenir.
     *  emailInUse: aynı adresle başka bir hesap vardır; kişi ikinci bir hesap açmak yerine onunla girip bu yolu bağlayabilir. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Result(boolean signedIn, String deviceKey, Boolean account, String name, String email, Boolean emailInUse) {}

    record SignUp(String ticket, String verifier, Boolean device, String code, String name, String password, String notice) {
        Ticket proof() {
            return new Ticket(ticket, verifier);
        }
    }

    record NewPassword(String ticket, String verifier, String password) {}

    record Confirmation(String password, String ticket, String verifier) {}

    private final People people;
    private final Identities identities;
    private final Proofs proofs;
    private final SignInProviders providers;
    private final SignInMail mail;
    private final Sessions sessions;

    SignInController(People people, Identities identities, Proofs proofs, SignInProviders providers, SignInMail mail, Sessions sessions) {
        this.people = people;
        this.identities = identities;
        this.proofs = proofs;
        this.providers = providers;
        this.mail = mail;
        this.sessions = sessions;
    }

    // Doğrulama

    @PostMapping(path = "/api/v1/people/with/{provider}", consumes = MediaType.APPLICATION_JSON_VALUE)
    Page start(@PathVariable("provider") String name, @RequestBody Start input) {
        var provider = providers.get(name);
        Proofs.checkChallenge(input.challenge());
        var started = new Started(name, input.challenge(), Boolean.TRUE.equals(input.app()), Proofs.secret(), Proofs.secret());
        return new Page(provider.url(proofs.start(started), started));
    }

    /** Google adresle, Apple formla döner. Oturum çerezi başka siteden gelen istekte gönderilmez ve gerekmez; isteği state tanıtır. */
    @GetMapping("/api/v1/people/with/{provider}/return")
    ResponseEntity<Void> returned(@PathVariable("provider") String name, @RequestParam(name = "state", required = false) String state,
            @RequestParam(name = "code", required = false) String code) throws InterruptedException {
        return finish(name, state, code, null);
    }

    @PostMapping(path = "/api/v1/people/with/{provider}/return", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    ResponseEntity<Void> posted(@PathVariable("provider") String name, @RequestParam(name = "state", required = false) String state,
            @RequestParam(name = "code", required = false) String code, @RequestParam(name = "user", required = false) String user) throws InterruptedException {
        return finish(name, state, code, user);
    }

    private ResponseEntity<Void> finish(String name, String state, String code, String user) throws InterruptedException {
        var provider = providers.get(name);
        var started = proofs.returned(state).filter(s -> s.provider().equals(name)).orElse(null);
        if (started == null) return back(false, "hata", "sure");
        // Kişi sağlayıcının sayfasında vazgeçti.
        if (code == null) return back(started.app(), "hata", "iptal");
        try {
            return back(started.app(), "bilet", proofs.prove(started.challenge(), provider.finish(code, started, user)));
        } catch (SignInProvider.Refused e) {
            LOG.warn("{} ile giriş olmadı: {}", name, e.getMessage());
            return back(started.app(), "hata", "dogrulanamadi");
        }
    }

    /** Değer # sonrasındadır; tarayıcı bu bölümü sunucuya göndermez. */
    private ResponseEntity<Void> back(boolean app, String key, String value) {
        var place = app ? "bakimgunlugu://giris?" + key + "=" + value : providers.address() + "/#giris-" + key + "=" + value;
        return ResponseEntity.status(HttpStatus.SEE_OTHER).location(URI.create(place)).build();
    }

    @PostMapping(path = "/api/v1/people/email", consumes = MediaType.APPLICATION_JSON_VALUE)
    TicketView email(Account person, @RequestBody EmailStart input, HttpServletRequest request) {
        if (!mail.ready()) throw missing();
        Proofs.checkChallenge(input.challenge());
        var address = SignInMail.checkedAddress(input.email());
        var wanted = person != null || identities.byEmail(address).isPresent() || people.maySignUp(input.invite());
        var code = SignInMail.newCode();
        mail.ask(address, request.getRemoteAddr(), code, wanted);
        return new TicketView(proofs.awaitCode(input.challenge(), code, address));
    }

    @PostMapping(path = "/api/v1/people/email/code", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void code(@RequestBody CodeEntry input) {
        proofs.enterCode(new Ticket(input.ticket(), input.verifier()), input.code());
    }

    // Biletin kullanılması

    /** Google ve Apple hesabı tanınıyorsa giriş yapar. E-posta tek başına içeri almaz; kişi yeni şifre belirler. */
    @PostMapping(path = "/api/v1/people/proof", consumes = MediaType.APPLICATION_JSON_VALUE)
    Result use(@RequestBody Use input, HttpServletRequest request, HttpServletResponse response) {
        var proven = proofs.look(input.proof());
        var known = identities.person(proven.provider(), proven.subject());
        if (proven.provider().equals(Identities.EMAIL)) return new Result(false, null, known.isPresent(), null, proven.email(), null);
        if (known.isEmpty()) return new Result(false, null, null, proven.name(), proven.email(), proven.emailSure() && identities.byEmail(proven.email()).isPresent() ? true : null);
        proofs.spend(input.proof());
        return open(known.get(), Boolean.TRUE.equals(input.device()), request, response);
    }

    @PostMapping(path = "/api/v1/people/sign-up", consumes = MediaType.APPLICATION_JSON_VALUE)
    Result signUp(@RequestBody SignUp input, HttpServletRequest request, HttpServletResponse response) {
        var proven = proofs.look(input.proof());
        var id = people.signUp(input, proven, () -> proofs.spend(input.proof()));
        return open(id, Boolean.TRUE.equals(input.device()) && !proven.provider().equals(Identities.EMAIL), request, response);
    }

    /** Şifresini unutan kişi, e-postasına gelen kodla yenisini belirler; eski oturumları kapanır. */
    @PostMapping(path = "/api/v1/people/password", consumes = MediaType.APPLICATION_JSON_VALUE)
    PeopleController.RecoveryCode reset(@RequestBody NewPassword input, HttpServletRequest request, HttpServletResponse response) {
        var ticket = new Ticket(input.ticket(), input.verifier());
        var proven = proofs.look(ticket);
        SignInGuard.checkNew(input.password());
        var id = proven.provider().equals(Identities.EMAIL) ? identities.person(proven.provider(), proven.subject()).orElse(null) : null;
        if (id == null) throw new ResponseStatusException(HttpStatus.CONFLICT, tr("Bu e-postayla hesap yok"));
        proofs.spend(ticket);
        var created = people.reset(id, input.password());
        sessions.open(created.session(), request, response);
        return new PeopleController.RecoveryCode(created.recoveryCode());
    }

    private Result open(String person, boolean device, HttpServletRequest request, HttpServletResponse response) {
        var entry = people.enter(person, device);
        sessions.open(entry.session(), request, response);
        return new Result(true, entry.deviceKey(), null, null, null, null);
    }

    // Girişi olan kişi

    /** Geri alınamayan veya hesaba kalıcı erişim veren işten önce kişi yeniden tanınır. Onay bu oturumda 10 dakika geçer. */
    @PostMapping(path = "/api/v1/account/confirm", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void confirm(Account person, @RequestBody Confirmation input, HttpServletRequest request) {
        if (input.ticket() == null) {
            people.confirm(person, input.password());
        } else {
            var ticket = new Ticket(input.ticket(), input.verifier());
            var proven = proofs.look(ticket);
            if (!identities.person(proven.provider(), proven.subject()).filter(person.id()::equals).isPresent()) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, tr("Bu, hesabınıza bağlı olan giriş değil"));
            }
            proofs.spend(ticket);
        }
        sessions.confirm(request, person.id());
    }

    @PostMapping(path = "/api/v1/account/sign-ins", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void add(Account person, @RequestBody Use input, HttpServletRequest request) {
        sessions.requireConfirmed(request, person.id());
        people.addWay(person, proofs.look(input.proof()), () -> proofs.spend(input.proof()));
    }

    @DeleteMapping("/api/v1/account/sign-ins/{provider}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(Account person, @PathVariable("provider") String provider, HttpServletRequest request) {
        sessions.requireConfirmed(request, person.id());
        var secrets = providers.secrets(identities, person.id(), List.of(provider));
        people.removeWay(person, provider);
        providers.revoke(secrets);
    }

    /** Öteki tarayıcılar ve telefonlar; bu oturum sürer. */
    @PostMapping("/api/v1/account/sign-out-others")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void signOutOthers(Account person, HttpServletRequest request, HttpServletResponse response) {
        sessions.open(people.signOutOthers(person), request, response);
    }

    private static ResponseStatusException missing() {
        return SignInProviders.missing();
    }
}
