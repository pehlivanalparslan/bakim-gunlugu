package org.bakimgunlugu;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.bakimgunlugu.Proofs.Proven;
import org.bakimgunlugu.Proofs.Started;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.web.client.RestTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Google ve Apple ile giriş (OpenID Connect, yetki kodu akışı). Kişi sağlayıcının kendi sayfasında girer; şifresi bize gelmez. Kimliği
 * sunucu sağlayıcıdan doğrudan alır ve imzasını, kime verildiğini, süresini ve bu girişe ait olduğunu (nonce) denetler.
 */
final class SignInProvider {
    private static final Duration LIMIT = Duration.ofSeconds(10);
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(LIMIT).build();

    /** Sağlayıcının yanıtı kabul edilmedi veya alınamadı. İletisi kişisel bilgi içermez. */
    static class Refused extends Exception {
        Refused(String message) {
            super(message);
        }
    }

    private final String name;
    private final String clientId;
    private final Supplier<String> clientSecret;
    private final String authorizeUrl;
    private final String tokenUrl;
    private final String revokeUrl;
    private final Map<String, String> extra;
    private final String returnUrl;
    private final NimbusJwtDecoder decoder;
    private final JsonMapper json;

    private SignInProvider(String name, String clientId, Supplier<String> clientSecret, String authorizeUrl, String tokenUrl, String keysUrl, String revokeUrl,
            Set<String> issuers, Map<String, String> extra, String address, JsonMapper json) {
        this.name = name;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.authorizeUrl = authorizeUrl;
        this.tokenUrl = tokenUrl;
        this.revokeUrl = revokeUrl;
        this.extra = extra;
        this.returnUrl = address + "/api/v1/people/with/" + name + "/return";
        this.json = json;
        var requests = new JdkClientHttpRequestFactory(HTTP);
        requests.setReadTimeout(LIMIT);
        decoder = NimbusJwtDecoder.withJwkSetUri(keysUrl).restOperations(new RestTemplate(requests)).build();
        OAuth2TokenValidator<Jwt> rules = new DelegatingOAuth2TokenValidator<>(List.of(new JwtTimestampValidator(),
                new JwtClaimValidator<Object>("exp", exp -> exp != null),
                new JwtClaimValidator<Object>("iss", iss -> iss != null && issuers.contains(iss.toString())),
                new JwtClaimValidator<Collection<String>>("aud", aud -> aud != null && aud.contains(clientId))));
        decoder.setJwtValidator(rules);
    }

    static SignInProvider google(String clientId, String clientSecret, String address, String testUrl, JsonMapper json) {
        var test = !testUrl.isEmpty();
        return new SignInProvider(Identities.GOOGLE, clientId, () -> clientSecret,
                test ? testUrl + "/authorize" : "https://accounts.google.com/o/oauth2/v2/auth",
                test ? testUrl + "/token" : "https://oauth2.googleapis.com/token",
                test ? testUrl + "/keys" : "https://www.googleapis.com/oauth2/v3/certs", null,
                test ? Set.of(testUrl) : Set.of("https://accounts.google.com", "accounts.google.com"),
                // Ortak bilgisayarda son giren kişinin hesabı sessizce seçilmesin.
                Map.of("scope", "openid email profile", "prompt", "select_account"), address, json);
    }

    static SignInProvider apple(String clientId, String teamId, String keyId, PrivateKey key, String address, String testUrl, JsonMapper json) {
        var base = testUrl.isEmpty() ? "https://appleid.apple.com/auth" : testUrl;
        return new SignInProvider(Identities.APPLE, clientId, () -> appleSecret(clientId, teamId, keyId, key),
                base + "/authorize", base + "/token", base + "/keys", base + "/revoke",
                Set.of(testUrl.isEmpty() ? "https://appleid.apple.com" : testUrl),
                // Ad veya e-posta istenince Apple yanıtı yalnız form olarak gönderir.
                Map.of("scope", "name email", "response_mode", "form_post"), address, json);
    }

    /** Apple'da sabit bir gizli değer yoktur; indirilen anahtarla kısa süreli bir belge imzalanır. */
    private static String appleSecret(String clientId, String teamId, String keyId, PrivateKey key) {
        try {
            var now = Instant.now();
            var token = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.ES256).keyID(keyId).build(), new JWTClaimsSet.Builder().issuer(teamId).subject(clientId)
                    .audience("https://appleid.apple.com").issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(300))).build());
            token.sign(new ECDSASigner(key, com.nimbusds.jose.jwk.Curve.P_256));
            return token.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException("Apple anahtarıyla imzalanamadı", e);
        }
    }

    String url(String state, Started started) {
        var values = new LinkedHashMap<>(extra);
        values.put("client_id", clientId);
        values.put("redirect_uri", returnUrl);
        values.put("response_type", "code");
        values.put("state", state);
        values.put("nonce", started.nonce());
        if (pkce()) {
            values.put("code_challenge", Proofs.challenge(started.providerVerifier()));
            values.put("code_challenge_method", "S256");
        }
        return authorizeUrl + "?" + form(values);
    }

    /** Apple PKCE'yi belgelemiyor; orada nonce ve gizli değer korur. */
    private boolean pkce() {
        return name.equals(Identities.GOOGLE);
    }

    /** user: Apple'ın yalnız ilk girişte, imzasız gönderdiği ad; formu doldurmaktan başka işte kullanılmaz. */
    Proven finish(String code, Started started, String user) throws Refused, InterruptedException {
        var values = new LinkedHashMap<>(Map.of("grant_type", "authorization_code", "code", code, "redirect_uri", returnUrl, "client_id", clientId, "client_secret", clientSecret.get()));
        if (pkce()) values.put("code_verifier", started.providerVerifier());
        var reply = post(tokenUrl, values);
        if (reply.statusCode() != 200) throw new Refused("Belge alınamadı, durum " + reply.statusCode());
        try {
            var tokens = json.readTree(reply.body());
            var token = decoder.decode(tokens.path("id_token").asString(""));
            if (!started.nonce().equals(token.getClaimAsString("nonce"))) throw new Refused("Belge bu girişe ait değil");
            if (token.getSubject() == null || token.getSubject().isBlank()) throw new Refused("Belgede kimlik yok");
            var email = token.getClaimAsString("email");
            // Apple bu alanı metin olarak da gönderebilir.
            var verified = "true".equals(String.valueOf(token.getClaims().get("email_verified")));
            // Google, kendi yönetmediği adresin bugün hâlâ bu kişide olduğuna söz vermez.
            var sure = email != null && verified && (name.equals(Identities.APPLE) || email.toLowerCase(java.util.Locale.ROOT).endsWith("@gmail.com") || token.getClaimAsString("hd") != null);
            var shown = name.equals(Identities.APPLE) ? appleName(user) : token.getClaimAsString("name");
            return new Proven(name, token.getSubject(), email, sure, shown, revokeUrl == null ? null : tokens.path("refresh_token").asString(null));
        } catch (JwtException | JacksonException e) {
            throw new Refused("Belge doğrulanamadı: " + e.getClass().getSimpleName());
        }
    }

    private String appleName(String user) {
        if (user == null || user.length() > 1000) return null;
        try {
            var parts = json.readTree(user).path("name");
            var full = (parts.path("firstName").asString("") + " " + parts.path("lastName").asString("")).strip();
            return full.isEmpty() ? null : full;
        } catch (JacksonException e) {
            return null;
        }
    }

    /** Hesap silinince veya yol kaldırılınca Apple'daki izin de kalkar. */
    void revoke(String secret) throws Refused, InterruptedException {
        if (revokeUrl == null) return;
        var reply = post(revokeUrl, Map.of("client_id", clientId, "client_secret", clientSecret.get(), "token", secret, "token_type_hint", "refresh_token"));
        if (reply.statusCode() != 200) throw new Refused("İzin kaldırılamadı, durum " + reply.statusCode());
    }

    private static HttpResponse<String> post(String url, Map<String, String> values) throws Refused, InterruptedException {
        try {
            return HTTP.send(HttpRequest.newBuilder(URI.create(url)).timeout(LIMIT).header("Content-Type", "application/x-www-form-urlencoded").header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(form(values))).build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new Refused("Ulaşılamadı: " + e.getClass().getSimpleName());
        }
    }

    private static String form(Map<String, String> values) {
        return values.entrySet().stream().map(v -> v.getKey() + "=" + URLEncoder.encode(v.getValue(), StandardCharsets.UTF_8)).collect(Collectors.joining("&"));
    }
}
