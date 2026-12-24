package org.bakimgunlugu.community;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Clock;
import java.time.ZoneId;
import java.util.ArrayList;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Sunucu yalnız uydurma kişilerle ve yalnız bu bilgisayarda çalışır. Gerçek kişilere açmak bir ayarı değiştirmekle olmaz:
 * aşağıdaki eksikler giderilip bu sınıf değiştirilmelidir.
 */
record Launch(boolean youth, String contact) {
    static final ZoneId TURKEY = ZoneId.of("Europe/Istanbul");

    @Configuration
    static class Beans {
        @Bean
        static Launch launch(@Value("${community.open}") boolean open, @Value("${community.youth}") boolean youth, @Value("${community.contact}") String contact,
                @Value("${server.address}") String address) throws UnknownHostException {
            if (open) {
                var missing = new ArrayList<String>();
                missing.add("e-Devlet yaş doğrulaması yazılmadı (5651 ek madde 4); bugün yalnız beyan edilen doğum tarihi soruluyor");
                missing.add("kalıcı veritabanı ve birden çok kopya için ortak oturum yok");
                missing.add("aydınlatma metni, açık rıza ve kullanım koşulları hukukçu onayından geçmedi");
                if (contact.isBlank()) missing.add("community.contact boş");
                throw new IllegalStateException("Topluluk gerçek kişilere açılamaz: " + String.join("; ", missing));
            }
            if (!InetAddress.getByName(address).isLoopbackAddress()) {
                throw new IllegalStateException("Deneme topluluğu ağa açılamaz; server.address 127.0.0.1 olmalı");
            }
            return new Launch(youth, contact);
        }

        @Bean
        static Clock clock() {
            return Clock.systemUTC();
        }
    }
}
