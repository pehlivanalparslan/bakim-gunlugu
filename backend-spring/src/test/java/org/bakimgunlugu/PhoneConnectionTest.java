package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.KeyStore;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;

/** Telefonun bağlandığı HTTPS kapısı. */
@ExtendWith(OutputCaptureExtension.class)
class PhoneConnectionTest {
    @TempDir
    Path folder;

    @Test
    void phonePortSpeaksOnlyHttpsAndAsksForLogin(CapturedOutput output) throws Exception {
        var port = freePort();
        var certificate = folder.resolve("anahtar/telefon.p12");
        String code;
        try (var server = start("kisisel,telefon", port)) {
            code = lastCode(output);
            var store = KeyStore.getInstance("PKCS12");
            try (var in = Files.newInputStream(certificate)) {
                store.load(in, "bakim-gunlugu".toCharArray());
            }
            assertEquals(PhoneConnection.code(store.getCertificate("telefon").getEncoded()), code);
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(certificate)));

            try (var phone = client(store)) {
                var session = get(phone, "https://127.0.0.1:" + port + "/api/v1/session");
                assertEquals(200, session.statusCode());
                assertTrue(session.headers().allValues("Set-Cookie").stream().allMatch(c -> c.contains("Secure")), "Çerez şifresiz bağlantıda gönderilmemeli");
                assertEquals(401, get(phone, "https://127.0.0.1:" + port + "/api/v1/days/today").statusCode());
                // Web'in kullandığı kapı eskisi gibi yalnız bu bilgisayarda ve http.
                assertEquals(200, get(phone, "http://127.0.0.1:" + server.getEnvironment().getProperty("local.server.port") + "/api/v1/session").statusCode());
                assertEquals("127.0.0.1", server.getEnvironment().getProperty("server.address"));
                assertEquals(400, get(phone, "http://127.0.0.1:" + port + "/api/v1/session").statusCode());
            }
            try (var stranger = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()) {
                assertThrows(SSLHandshakeException.class, () -> get(stranger, "https://127.0.0.1:" + port + "/api/v1/session"));
            }
        }
        // Yeniden başlatınca kod değişmez; telefonu yeniden bağlamak gerekmez.
        start("kisisel,telefon", port).close();
        assertEquals(code, lastCode(output));
    }

    @Test
    void personalDiaryStaysClosedToTheNetworkByDefault(CapturedOutput output) {
        start("kisisel", null).close();
        assertFalse(output.getAll().contains("güvenlik kodu"));
        assertFalse(Files.exists(folder.resolve("anahtar/telefon.p12")));
    }

    @Test
    void refusesToOpenTheDiaryWithoutLogin() {
        assertThrows(Exception.class, () -> start("telefon", freePort()));
    }

    private ConfigurableApplicationContext start(String profiles, Integer phonePort) {
        var args = Stream.concat(Stream.of("--server.port=0", "--spring.profiles.active=" + profiles,
                "--separate-doses.file=" + folder.resolve("onay.json"), "--diary.database=" + folder.resolve("kisisel.db"),
                "--diary.key-file=" + folder.resolve("anahtar/gunluk.key"), "--diary.phone-certificate=" + folder.resolve("anahtar/telefon.p12")),
                Stream.ofNullable(phonePort).map(p -> "--diary.phone-port=" + p));
        return new SpringApplicationBuilder(Application.class).run(args.toArray(String[]::new));
    }

    private static int freePort() throws IOException {
        try (var socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static String lastCode(CapturedOutput output) {
        return Pattern.compile("güvenlik kodu: ([A-Z2-7]{4}(?:-[A-Z2-7]{4}){3})").matcher(output.getAll())
                .results().reduce((a, b) -> b).orElseThrow().group(1);
    }

    /** Yalnız bu sertifikaya güvenir. */
    private static HttpClient client(KeyStore store) throws Exception {
        var trusted = KeyStore.getInstance("PKCS12");
        trusted.load(null, null);
        trusted.setCertificateEntry("telefon", store.getCertificate("telefon"));
        var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(trusted);
        var tls = SSLContext.getInstance("TLS");
        tls.init(null, trust.getTrustManagers(), null);
        return HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).sslContext(tls).build();
    }

    private static HttpResponse<String> get(HttpClient client, String url) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofString());
    }
}
