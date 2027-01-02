package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/** Ayarları verilmiş giriş sağlayıcıları. Ayarı olmayanın düğmesi istemcide görünmez. */
@Component
class SignInProviders {
    private static final Logger LOG = LoggerFactory.getLogger(SignInProviders.class);

    private final Map<String, SignInProvider> all = new HashMap<>();
    private final String address;

    SignInProviders(JsonMapper json, @Value("${sign-in.address}") String address, @Value("${sign-in.google-id}") String googleId, @Value("${sign-in.google-secret}") String googleSecret,
            @Value("${sign-in.apple-id}") String appleId, @Value("${sign-in.apple-team-id}") String teamId, @Value("${sign-in.apple-key-id}") String keyId,
            @Value("${sign-in.apple-key}") String key, @Value("${sign-in.apple-key-file}") String keyFile, @Value("${sign-in.test-url}") String testUrl)
            throws IOException, GeneralSecurityException {
        this.address = address.replaceAll("/+$", "");
        if (googleId.isBlank() && appleId.isBlank()) return;
        if (!this.address.matches("https://[^/?#]+|http://(localhost|127\\.0\\.0\\.1)(:\\d+)?")) {
            throw new IllegalStateException("sign-in.address, sitenin https:// ile başlayan adresi olmalı");
        }
        if (!googleId.isBlank()) {
            if (googleSecret.isBlank()) throw new IllegalStateException("sign-in.google-secret de gerekir");
            all.put(Identities.GOOGLE, SignInProvider.google(googleId, googleSecret, this.address, testUrl, json));
        }
        if (!appleId.isBlank()) {
            var text = keyFile.isBlank() ? key : Files.readString(Path.of(keyFile));
            if (teamId.isBlank() || keyId.isBlank() || text.isBlank()) {
                throw new IllegalStateException("sign-in.apple-team-id, sign-in.apple-key-id ve sign-in.apple-key (veya apple-key-file) de gerekir");
            }
            all.put(Identities.APPLE, SignInProvider.apple(appleId, teamId, keyId, ApplePush.readKey(text), this.address, testUrl, json));
        }
    }

    boolean has(String name) {
        return all.containsKey(name);
    }

    SignInProvider get(String name) {
        var provider = all.get(name);
        if (provider == null) throw missing();
        return provider;
    }

    String address() {
        return address;
    }

    /** Silmeden önce okunur, silindikten sonra geri verilir. */
    Map<String, String> secrets(Identities identities, String person, Collection<String> names) {
        var found = new HashMap<String, String>();
        for (var name : names) if (has(name)) identities.secret(person, name).ifPresent(s -> found.put(name, s));
        return found;
    }

    /** Sağlayıcıya ulaşılamaması kişinin kendi verisini silmesini engellemez; izni sağlayıcının sayfasından da kaldırabilir. */
    void revoke(Map<String, String> secrets) {
        secrets.forEach((name, secret) -> {
            try {
                all.get(name).revoke(secret);
            } catch (SignInProvider.Refused e) {
                LOG.warn("{} izni kaldırılamadı: {}", name, e.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, tr("Bu giriş yolu sunucuda açık değil"));
    }
}
