package org.bakimgunlugu;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.web.filter.OncePerRequestFilter;

/** Kullanıcının HTTPS ile gelmediğini yük dengeleyicinin bildirdiği istekleri reddeder. */
class HttpsOnly extends OncePerRequestFilter {
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        if (request.isSecure()) chain.doFilter(request, response);
        else response.sendError(HttpServletResponse.SC_FORBIDDEN, "Yalnız HTTPS");
    }
}
