package org.bakimgunlugu.community;

import static org.bakimgunlugu.community.Texts.tr;

import jakarta.servlet.DispatcherType;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
class Security implements WebMvcConfigurer {
    private final Members members;
    private final Moderation moderation;

    Security(Members members, Moderation moderation) {
        this.members = members;
        this.moderation = moderation;
    }

    @Bean
    static SecurityFilterChain access(HttpSecurity http, @Value("${meetings.browser-url}") String meetings) throws Exception {
        // Aynı bilgisayardaki günlük sunucusunun belirteciyle karışmasın.
        var csrf = CookieCsrfTokenRepository.withHttpOnlyFalse();
        csrf.setCookieName("TOPLULUK-XSRF");
        var api = meetings.isBlank() ? "" : " " + meetings + " " + meetings.replaceFirst("^ws", "http");
        return http.formLogin(AbstractHttpConfigurer::disable).httpBasic(AbstractHttpConfigurer::disable).logout(AbstractHttpConfigurer::disable).requestCache(AbstractHttpConfigurer::disable)
                .csrf(c -> c.spa().csrfTokenRepository(csrf))
                // Başkalarının yazdığı metin gösterilir; dışarıdan betik, görsel ve form hedefi kapalıdır.
                .headers(h -> h.contentSecurityPolicy(p -> p.policyDirectives("default-src 'self'; connect-src 'self'" + api + "; media-src 'self' blob:; frame-ancestors 'none'; base-uri 'none'; form-action 'self'"))
                        .referrerPolicy(r -> r.policy(ReferrerPolicy.NO_REFERRER)))
                .exceptionHandling(e -> e.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                // Kimin ne yapabileceğine, üyeyi veritabanından okuyan denetleyiciler karar verir.
                .authorizeHttpRequests(a -> a.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers("/api/v1/session/**", "/api/v1/members", "/topluluk.html", "/", "/assets/**").permitAll()
                        .anyRequest().authenticated())
                .build();
    }

    /** Giriş SessionController'dadır; Spring'in kendi ürettiği varsayılan kullanıcı oluşmasın. */
    @Bean
    static AuthenticationManager noOtherLogin() {
        return authentication -> {
            throw new BadCredentialsException("Kullanılmaz");
        };
    }

    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        registry.addRedirectViewController("/", "/topluluk.html");
    }

    /** Üye her istekte veritabanından okunur: askı ve silinen hesap ilk istekte geçerli olur. */
    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(new HandlerMethodArgumentResolver() {
            @Override
            public boolean supportsParameter(MethodParameter parameter) {
                return parameter.getParameterType() == Member.class;
            }

            @Override
            public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer container, NativeWebRequest request, WebDataBinderFactory binder) {
                var member = members.signedIn(SecurityContextHolder.getContext().getAuthentication().getName())
                        .orElseThrow(() -> new Refusal(HttpStatus.UNAUTHORIZED, "signed-out", tr("Oturum kapandı")));
                moderation.seen(member);
                return member;
            }
        });
    }
}
