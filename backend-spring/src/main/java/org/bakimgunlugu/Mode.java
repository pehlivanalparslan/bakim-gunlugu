package org.bakimgunlugu;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Örnek kip sentetik veri ve sabit saatle, kişisel kip boş günlük ve gerçek saatle çalışır.
 * `behindProxy`: HTTPS'i önündeki yük dengeleyici karşılar (bulut); sunucu birden çok kopya olabilir, diski geçicidir.
 */
record Mode(boolean personal, boolean behindProxy) {
    /** Örnek verinin "şimdi" saati. */
    private static final String SAMPLE_NOW = "2026-12-23T14:00:00+03:00";

    @Configuration
    static class Beans {
        @Bean
        static Mode mode(@Value("${diary.personal}") boolean personal, @Value("${diary.behind-proxy}") boolean behindProxy, @Value("${server.address}") String address,
                @Value("${server.ssl.bundle:}${server.ssl.key-store:}${server.ssl.certificate:}") String tls) throws UnknownHostException {
            // Şifre ve sağlık verisi ağda açık gitmesin.
            if (personal && !behindProxy && tls.isEmpty() && !InetAddress.getByName(address).isLoopbackAddress()) {
                throw new IllegalStateException("Kişisel günlük ağa yalnız HTTPS ile açılabilir (server.ssl ayarları)");
            }
            return new Mode(personal, behindProxy);
        }

        @Bean
        static Clock clock(Mode mode) {
            return mode.personal() ? Clock.systemUTC() : Clock.fixed(CareRules.instant(SAMPLE_NOW), CareRules.TURKEY);
        }
    }
}
