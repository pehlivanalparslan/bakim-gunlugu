package org.bakimgunlugu;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Google ve Apple'ın yerine belge veren sunucu ile gönderilen postaları tutan posta sunucusu. Kişiler uydurmadır. */
class FakeSignIn implements AutoCloseable {
    final List<Map<String, String>> tokenRequests = new CopyOnWriteArrayList<>();
    final List<Map<String, String>> revoked = new CopyOnWriteArrayList<>();
    final List<String> mails = new CopyOnWriteArrayList<>();
    /** Sıradaki belgenin içeriği. */
    Consumer<JWTClaimsSet.Builder> claims = c -> {};
    /** true: belge, sağlayıcının yayımlamadığı bir anahtarla imzalanır. */
    boolean forged;

    private final HttpServer http;
    private final ServerSocket smtp;
    private final RSAKey key;
    private final RSAKey otherKey;
    private final String url;

    FakeSignIn() {
        try {
            key = new RSAKeyGenerator(2048).keyID("bir").generate();
            otherKey = new RSAKeyGenerator(2048).keyID("bir").generate();
            http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            url = "http://127.0.0.1:" + http.getAddress().getPort();
            http.createContext("/keys", e -> answer(e, 200, new JWKSet(key.toPublicJWK()).toString()));
            http.createContext("/token", e -> {
                var request = values(new String(e.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                tokenRequests.add(request);
                answer(e, 200, "{\"id_token\":\"" + token(request.get("client_id")) + "\",\"refresh_token\":\"yenileme-" + tokenRequests.size() + "\"}");
            });
            http.createContext("/revoke", e -> {
                revoked.add(values(new String(e.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
                answer(e, 200, "");
            });
            http.start();
            smtp = new ServerSocket(0, 10, InetAddress.getLoopbackAddress());
            Thread.startVirtualThread(this::receive);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    String[] settings(String... more) {
        try {
            var pair = KeyPairGenerator.getInstance("EC");
            pair.initialize(256);
            var appleKey = Base64.getEncoder().encodeToString(pair.generateKeyPair().getPrivate().getEncoded());
            var all = new ArrayList<>(List.of("--sign-in.address=https://gunluk.example", "--sign-in.test-url=" + url, "--sign-in.google-id=google-kimligi", "--sign-in.google-secret=gizli",
                    "--sign-in.apple-id=apple.kimligi", "--sign-in.apple-team-id=EKIP", "--sign-in.apple-key-id=ANAHTAR", "--sign-in.apple-key=" + appleKey,
                    "--sign-in.mail-host=127.0.0.1", "--sign-in.mail-port=" + smtp.getLocalPort(), "--sign-in.mail-from=giris@gunluk.example", "--sign-in.mail-encrypted=false",
                    "--sign-in.mail-reply-after=0s"));
            all.addAll(Arrays.asList(more));
            return all.toArray(String[]::new);
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private String token(String client) {
        try {
            var body = new JWTClaimsSet.Builder().issuer(url).audience(client).issueTime(new Date()).expirationTime(Date.from(Instant.now().plusSeconds(600)));
            claims.accept(body);
            var token = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("bir").build(), body.build());
            token.sign(new RSASSASigner(forged ? otherKey : key));
            return token.serialize();
        } catch (com.nimbusds.jose.JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    static Map<String, String> values(String form) {
        return Arrays.stream(form.split("&")).filter(p -> p.contains("=")).map(p -> p.split("=", 2))
                .collect(Collectors.toMap(p -> p[0], p -> URLDecoder.decode(p[1], StandardCharsets.UTF_8), (a, b) -> b, HashMap::new));
    }

    /** Son postadaki kod. */
    String code() {
        var code = Pattern.compile("(\\d{4}) (\\d{4})").matcher(mails.getLast());
        if (!code.find()) throw new AssertionError(mails.getLast());
        return code.group(1) + " " + code.group(2);
    }

    private static void answer(HttpExchange exchange, int status, String text) throws IOException {
        var bytes = text.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private void receive() {
        while (true) {
            try (var client = smtp.accept()) {
                talk(client);
            } catch (IOException e) {
                if (smtp.isClosed()) return;
            }
        }
    }

    private void talk(Socket client) throws IOException {
        var in = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8));
        say(client, "220 deneme");
        for (var line = in.readLine(); line != null; line = in.readLine()) {
            if (line.equals("DATA")) {
                say(client, "354 yaz");
                var mail = new StringBuilder();
                for (var part = in.readLine(); !part.equals("."); part = in.readLine()) mail.append(part).append('\n');
                mails.add(mail.toString());
            }
            say(client, line.startsWith("QUIT") ? "221 hoşça kal" : "250 tamam");
            if (line.startsWith("QUIT")) return;
        }
    }

    private static void say(Socket client, String line) throws IOException {
        client.getOutputStream().write((line + "\r\n").getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public void close() {
        http.stop(0);
        try {
            smtp.close();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
