package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandlerImpl;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.CsrfFilter;

@Configuration
class Security {
    private static final String SIGN_IN_RETURN = "/api/v1/people/with/*/return";

    /** Örnek kip telefon uygulamaları için eskisi gibi açıktır; yalnız sentetik veri içerir. */
    @Bean
    static SecurityFilterChain access(HttpSecurity http, Mode mode, CurrentDiary current, Members members, People people, Diaries diaries, AccessRules rules) throws Exception {
        http.formLogin(AbstractHttpConfigurer::disable).httpBasic(AbstractHttpConfigurer::disable).logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .exceptionHandling(e -> e.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED))
                        .accessDeniedHandler((request, response, denied) -> {
                            if (denied instanceof CsrfException) {
                                new AccessDeniedHandlerImpl().handle(request, response, denied);
                                return;
                            }
                            response.setStatus(HttpStatus.FORBIDDEN.value());
                            response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
                            response.getOutputStream().write(("{\"status\":403,\"detail\":\"" + reason(request) + "\"}").getBytes(StandardCharsets.UTF_8));
                        }));
        // Sağlık denetimini kümenin kendisi, HTTPS olmadan yapar.
        http.authorizeHttpRequests(a -> a.requestMatchers(HttpMethod.GET, HttpsOnly.PROBES).permitAll());
        http.addFilterBefore(current.many() ? new DiaryFilter(people, diaries, members) : new PersonFilter(mode, members), AuthorizationFilter.class);
        // Yük dengeleyici HTTP'yi de kabul edecek biçimde kurulduysa şifre ve kayıtlar açık gitmesin.
        if (mode.behindProxy()) http.addFilterBefore(new HttpsOnly(), CsrfFilter.class);
        if (!mode.personal()) {
            return http.csrf(AbstractHttpConfigurer::disable).authorizeHttpRequests(a -> a.anyRequest().permitAll()).build();
        }
        if (current.many()) {
            http.authorizeHttpRequests(a -> a
                    .requestMatchers(HttpMethod.POST, "/api/v1/people/**", "/api/v1/people").permitAll()
                    .requestMatchers(HttpMethod.GET, SIGN_IN_RETURN).permitAll()
                    .requestMatchers("/api/v1/account/**").access((user, context) -> new AuthorizationDecision(context.getRequest().getAttribute(DiaryFilter.ACCOUNT) != null))
                    // Günlüğü çerezdeki anahtar söyler; anahtara ve onaya ScreenController bakar.
                    .requestMatchers("/api/v1/screen").permitAll());
        }
        // Zamanlayıcının çerezi yoktur; isteği yalnız kodla tanınır. Google ve Apple'ın gönderdiği yanıtı da tek kullanımlık state tanıtır.
        return http.csrf(c -> c.spa().ignoringRequestMatchers(PushTick.PATH, SIGN_IN_RETURN))
                .authorizeHttpRequests(a -> a
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        // İmajda sunucuyla birlikte gelen web uygulaması; kayıt içermez, giriş ekranını gösterir.
                        .requestMatchers(HttpMethod.GET, "/", "/index.html", "/gorusme.html", "/assets/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/session").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/session", "/api/v1/account", "/api/v1/join").permitAll()
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/session").authenticated()
                        .requestMatchers(HttpMethod.POST, PushTick.PATH).permitAll()
                        // Televizyon ekranı oturum açmaz; ScreenController çerezindeki anahtara bakar.
                        .requestMatchers("/api/v1/screen").access((user, context) -> new AuthorizationDecision(rules.allowedByConsent(context)))
                        .anyRequest().access(rules))
                .build();
    }

    private static String reason(HttpServletRequest request) {
        return request.getAttribute(AccessRules.NO_CONSENT) == null ? tr("Bu bölüm sizinle paylaşılmıyor")
                : noConsent();
    }

    static String noConsent() {
        return tr("Günlük sahibi aydınlatma metnini henüz onaylamadı. Günlüğün web sayfasında giriş yapıp onaylayınca kayıtlar açılır");
    }

    /** Giriş SessionController'dadır; Spring'in kendi ürettiği varsayılan kullanıcı oluşmasın. */
    @Bean
    static AuthenticationManager noOtherLogin() {
        return authentication -> {
            throw new BadCredentialsException("Kullanılmaz");
        };
    }
}
