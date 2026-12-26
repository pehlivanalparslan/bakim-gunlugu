package org.bakimgunlugu.community;

import static org.bakimgunlugu.community.Texts.tr;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.util.List;
import org.bakimgunlugu.community.Members.Author;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Giriş, hesap açma, hesabı silme ve engellenenler. */
@RestController
@RequestMapping("/api/v1")
class SessionController {
    /** Yaşı tutmayan kişi, tarihi değiştirip hemen yeniden denemesin. Tarihin kendisi saklanmaz. */
    private static final String TOO_YOUNG = "too-young";

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record State(String contact, boolean youth, boolean meetings, List<Sample> samples, Me me) {}

    record Sample(String id, String name, Space space, boolean moderator) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Me(String id, String name, Space space, boolean moderator, String suspendedUntil, String suspendedReason, boolean consentNeeded) {}

    record Login(String name, String password) {}

    record Recover(String name, String code, String password) {}

    /** Yalnız bu yanıtta görünür. */
    record Code(String recoveryCode) {}

    record Leave(String password) {}

    private final Members members;
    private final Launch launch;
    private final MeetingServer meetings;
    private final Clock clock;
    private final HttpSessionSecurityContextRepository sessions = new HttpSessionSecurityContextRepository();

    SessionController(Members members, Launch launch, MeetingServer meetings, Clock clock) {
        this.members = members;
        this.launch = launch;
        this.meetings = meetings;
        this.clock = clock;
    }

    @GetMapping("/session")
    State state(Authentication who) {
        var now = clock.instant();
        var me = who == null ? null : members.signedIn(who.getName()).map(m -> new Me(m.id(), m.name(), m.space(null, now), m.moderator(),
                m.suspended(now) ? Times.iso(m.suspendedUntil()) : null, m.suspended(now) ? m.suspendedReason() : null, m.consentNeeded())).orElse(null);
        return new State(launch.contact(), launch.youth(), meetings.ready(), members.samples().stream().filter(m -> launch.youth() || m.adult(now))
                .map(m -> new Sample(m.id(), m.name(), m.space(null, now), m.moderator())).toList(), me);
    }

    @PostMapping("/session")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void signIn(@RequestBody Login input, HttpServletRequest request, HttpServletResponse response) {
        start(members.verify(input.name(), input.password()), request, response);
    }

    /** Uydurma kişiler şifresizdir; gerçek hesaba buradan girilemez. */
    @PostMapping("/session/sample/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void signInAsSample(@PathVariable String id, HttpServletRequest request, HttpServletResponse response) {
        if (members.samples().stream().noneMatch(m -> m.id().equals(id))) throw Refusal.missing();
        start(id, request, response);
    }

    @DeleteMapping("/session")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void signOut(HttpServletRequest request) {
        SecurityContextHolder.clearContext();
        var session = request.getSession(false);
        if (session != null) session.invalidate();
    }

    @PostMapping("/session/recovery")
    Code recover(@RequestBody Recover input, HttpServletRequest request, HttpServletResponse response) {
        return begin(members.recover(input.name(), input.code(), input.password()), request, response);
    }

    @PostMapping("/members")
    Code join(@RequestBody Members.NewMember input, HttpServletRequest request, HttpServletResponse response) {
        var session = request.getSession();
        if (session.getAttribute(TOO_YOUNG) != null) throw Refusal.forbidden(TOO_YOUNG, tr("Topluluk 15 yaşından küçüklere açık değildir. Anne veya babanız kendi adına katılabilir"));
        if (input.born() != null && Members.tooYoung(input.born(), members.today())) session.setAttribute(TOO_YOUNG, true);
        return begin(members.join(input), request, response);
    }

    private Code begin(Members.Joined member, HttpServletRequest request, HttpServletResponse response) {
        start(member.id(), request, response);
        return new Code(member.recoveryCode());
    }

    @PutMapping("/me/consent")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void consent(Member me) {
        members.consent(me);
    }

    @DeleteMapping("/me")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void leave(Member me, @RequestBody Leave input, HttpServletRequest request) {
        members.delete(me, input.password());
        signOut(request);
    }

    /** Kişinin toplulukta saklanan bütün verisi (KVKK madde 11). */
    @GetMapping("/me/data")
    Members.Export data(Member me) {
        return members.export(me);
    }

    @GetMapping("/blocks")
    List<Author> blocks(Member me) {
        return members.blocked(me);
    }

    @PostMapping("/blocks/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void block(Member me, @PathVariable String id) {
        members.block(me, id);
    }

    @DeleteMapping("/blocks/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void unblock(Member me, @PathVariable String id) {
        members.unblock(me, id);
    }

    /** Girişten önceki oturum kimliği geçersiz olur. */
    private void start(String id, HttpServletRequest request, HttpServletResponse response) {
        if (request.getSession(false) != null) request.changeSessionId();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(members.session(id), null, AuthorityUtils.NO_AUTHORITIES));
        SecurityContextHolder.setContext(context);
        sessions.saveContext(context, request, response);
    }
}
