package org.bakimgunlugu;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/** Oturumdaki kimliği kişiye çevirir. Erişimi bitmiş, iptal edilmiş veya yeniden davet edilmiş kişinin oturumunu kapatır. */
class PersonFilter extends OncePerRequestFilter {
    static final String PERSON = "person";

    private final Mode mode;
    private final Members members;

    PersonFilter(Mode mode, Members members) {
        this.mode = mode;
        this.members = members;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        var user = SecurityContextHolder.getContext().getAuthentication();
        if (!mode.personal()) {
            request.setAttribute(PERSON, members.owner());
        } else if (user != null && !(user instanceof AnonymousAuthenticationToken)) {
            Optional<Person> person = members.signedIn(user.getName());
            if (person.isPresent()) {
                request.setAttribute(PERSON, person.get());
            } else {
                end(request);
            }
        }
        chain.doFilter(request, response);
    }

    static void end(HttpServletRequest request) {
        // Boş bırakılırsa yanıt "yetkin yok" (403) olur; istemcinin giriş ekranına dönmesi için "giriş yok" (401) gerekir.
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new AnonymousAuthenticationToken("ended", "anonymous", AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS")));
        SecurityContextHolder.setContext(context);
        var session = request.getSession(false);
        if (session != null) session.invalidate();
    }
}
