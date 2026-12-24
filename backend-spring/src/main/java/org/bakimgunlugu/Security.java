package org.bakimgunlugu;

import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.CsrfConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.csrf.CsrfFilter;

@Configuration
class Security {
    /** Örnek kip telefon uygulamaları için eskisi gibi açıktır; yalnız sentetik veri içerir. */
    @Bean
    static SecurityFilterChain access(HttpSecurity http, Mode mode) throws Exception {
        http.formLogin(AbstractHttpConfigurer::disable).httpBasic(AbstractHttpConfigurer::disable).logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .exceptionHandling(e -> e.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)));
        // Sağlık denetimini kümenin kendisi, HTTPS olmadan yapar.
        http.authorizeHttpRequests(a -> a.requestMatchers(HttpMethod.GET, HttpsOnly.PROBES).permitAll());
        // Yük dengeleyici HTTP'yi de kabul edecek biçimde kurulduysa şifre ve kayıtlar açık gitmesin.
        if (mode.behindProxy()) http.addFilterBefore(new HttpsOnly(), CsrfFilter.class);
        if (!mode.personal()) {
            return http.csrf(AbstractHttpConfigurer::disable).authorizeHttpRequests(a -> a.anyRequest().permitAll()).build();
        }
        return http.csrf(CsrfConfigurer::spa)
                .authorizeHttpRequests(a -> a
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        // İmajda sunucuyla birlikte gelen web uygulaması; kayıt içermez, giriş ekranını gösterir.
                        .requestMatchers(HttpMethod.GET, "/", "/index.html", "/assets/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/session").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/session", "/api/v1/account").permitAll()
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
}
