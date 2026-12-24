package org.bakimgunlugu.community;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * İsteğin dili. Accept-Language kullanılmaz: tarayıcı ve telefon onu cihazın diline göre kendiliğinden gönderir, uygulamada seçilen dil ayrıdır.
 * Güvenlik süzgecinden önce çalışır; onun yazdığı iletiler de aynı dildedir.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class LanguageFilter extends OncePerRequestFilter {
    static final String HEADER = "App-Language";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        Texts.use(request.getHeader(HEADER));
        try {
            chain.doFilter(request, response);
        } finally {
            Texts.clear();
        }
    }
}
