package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.web.filter.OncePerRequestFilter;

/** Kullanıcının HTTPS ile gelmediğini yük dengeleyicinin bildirdiği istekleri reddeder. */
class HttpsOnly extends OncePerRequestFilter {
    static final String[] PROBES = {"/livez", "/readyz"};

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return List.of(PROBES).contains(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        if (request.isSecure()) chain.doFilter(request, response);
        else response.sendError(HttpServletResponse.SC_FORBIDDEN, tr("Yalnız HTTPS"));
    }
}
