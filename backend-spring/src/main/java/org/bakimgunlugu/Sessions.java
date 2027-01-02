package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.Serializable;
import java.time.Duration;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Şifresi doğrulanan kişinin oturumu. */
@Component
class Sessions {
    private static final String CONFIRMED = "confirmed";
    private static final Duration CONFIRMATION = Duration.ofMinutes(10);

    private record Confirmed(String person, long until) implements Serializable {}

    private final HttpSessionSecurityContextRepository contexts = new HttpSessionSecurityContextRepository();

    /** Girişten önceki oturum kimliği geçersiz olur. */
    void open(String login, HttpServletRequest request, HttpServletResponse response) {
        var old = request.getSession(false);
        if (old != null) {
            request.changeSessionId();
            old.removeAttribute(CONFIRMED);
        }
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(login, null, AuthorityUtils.NO_AUTHORITIES));
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context, request, response);
    }

    /** Kişi az önce yeniden tanındı; kısa bir süre geri alınamayan işleri yapabilir. */
    void confirm(HttpServletRequest request, String person) {
        request.getSession().setAttribute(CONFIRMED, new Confirmed(person, Instant.now().plus(CONFIRMATION).toEpochMilli()));
    }

    void requireConfirmed(HttpServletRequest request, String person) {
        var session = request.getSession(false);
        if (session == null || !(session.getAttribute(CONFIRMED) instanceof Confirmed c) || !c.person().equals(person) || c.until() < System.currentTimeMillis()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, tr("Bu işten önce kimliğinizi yeniden doğrulayın"));
        }
    }

    void close(HttpServletRequest request) {
        SecurityContextHolder.clearContext();
        var session = request.getSession(false);
        if (session != null) session.invalidate();
    }
}
