package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Birden çok günlüklü sunucuda PersonFilter'ın yerine: oturumdaki kişiyi bulur, istediği günlüğe üye mi bakar ve isteğin geri kalanını
 * o günlüğün içinde yürütür. Günlüğü istek söyler, oturum değil: iki sekmede iki çocuğun günlüğü açıkken kayıt ötekine gitmesin.
 * Hangi günlüğün cevap verdiği yanıtta da yazar.
 */
class DiaryFilter extends OncePerRequestFilter {
    static final String HEADER = "Diary-Id";
    /** Tarayıcının bağlantıyla açtığı belge ve indirme başlık gönderemez; günlüğü adreste söyler. Yalnız okuma içindir. */
    static final String PARAMETER = "diary";
    static final String ACCOUNT = "account";

    private final People people;
    private final Diaries diaries;
    private final Members members;

    DiaryFilter(People people, Diaries diaries, Members members) {
        this.people = people;
        this.diaries = diaries;
        this.members = members;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        var user = SecurityContextHolder.getContext().getAuthentication();
        if (user == null || user instanceof AnonymousAuthenticationToken) {
            chain.doFilter(request, response);
            return;
        }
        var account = people.signedIn(user.getName());
        if (account.isEmpty()) {
            PersonFilter.end(request);
            chain.doFilter(request, response);
            return;
        }
        request.setAttribute(ACCOUNT, account.get());
        var path = request.getRequestURI();
        var asked = request.getHeader(HEADER) != null || !request.getMethod().equals("GET") ? request.getHeader(HEADER) : request.getParameter(PARAMETER);
        var session = path.equals("/api/v1/session");
        // Kişinin kendisiyle ilgili adresler hiçbir günlüğe dokunmaz; ekranın günlüğünü çerezi söyler (ScreenDiaries).
        if (!path.startsWith("/api/v1/") || path.startsWith("/api/v1/account") || path.startsWith("/api/v1/people") || path.equals("/api/v1/screen") || session && (asked == null || !request.getMethod().equals("GET"))) {
            chain.doFilter(request, response);
            return;
        }
        var memberships = people.memberships(account.get());
        if (asked == null && memberships.size() > 1) {
            refuse(response, HttpStatus.CONFLICT, tr("Birden çok günlüğe katıldınız ve bu istek hangisi için olduğunu söylemiyor. Uygulamayı güncelleyin"));
            return;
        }
        var chosen = memberships.stream().filter(m -> asked == null || m.diary().equals(asked)).findFirst().orElse(null);
        Optional<Person> person = chosen == null ? Optional.empty() : diaries.in(chosen.diary(), () -> members.active(chosen.member()));
        if (person.isEmpty()) {
            // Günlüğün var olup olmadığı söylenmez.
            refuse(response, HttpStatus.FORBIDDEN, asked == null && chosen == null ? tr("Henüz bir günlüğünüz yok") : tr("Bu günlüğe erişiminiz yok veya sona erdi"));
            return;
        }
        request.setAttribute(PersonFilter.PERSON, person.get());
        response.setHeader(HEADER, chosen.diary());
        var failure = diaries.in(chosen.diary(), () -> {
            try {
                chain.doFilter(request, response);
                return null;
            } catch (IOException | ServletException e) {
                return e;
            }
        });
        if (failure instanceof IOException e) throw e;
        if (failure instanceof ServletException e) throw e;
    }

    private static void refuse(HttpServletResponse response, HttpStatus status, String detail) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.getOutputStream().write(("{\"status\":" + status.value() + ",\"detail\":\"" + detail + "\"}").getBytes(StandardCharsets.UTF_8));
    }
}
