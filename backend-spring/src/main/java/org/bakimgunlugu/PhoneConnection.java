package org.bakimgunlugu;

import java.io.IOException;
import java.math.BigInteger;
import java.net.Inet4Address;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.stream.Collectors;
import org.apache.catalina.connector.Connector;
import org.apache.coyote.http11.AbstractHttp11Protocol;
import org.apache.tomcat.util.net.SSLHostConfig;
import org.apache.tomcat.util.net.SSLHostConfigCertificate;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Telefonun aynı ağdan bağlandığı ikinci kapı; yalnız HTTPS konuşur. Sertifikayı sunucu kendisi üretir. Telefon,
 * kullanıcının yazdığı güvenlik kodu sertifikayla uyuşmuyorsa şifreyi göndermez.
 */
@Component
@ConditionalOnExpression("${diary.phone-port} != 0")
class PhoneConnection implements WebServerFactoryCustomizer<TomcatServletWebServerFactory> {
    private static final String ALIAS = "telefon";
    /** Yalnız dosya biçimi istediği için vardır; dosyayı koruyan, sahibinden başkasının okuyamamasıdır. */
    private static final String STORE_PASSWORD = "bakim-gunlugu";
    /** 80 bit: aynı kodu veren başka bir sertifika üretmek pratikte mümkün değildir. */
    private static final int CODE_BYTES = 10;
    private static final String CODE_LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

    private final int port;
    private final Path file;
    private final String code;

    PhoneConnection(Mode mode, @Value("${diary.phone-port}") int port, @Value("${diary.phone-certificate}") Path file)
            throws IOException, GeneralSecurityException, InterruptedException {
        if (!mode.personal()) throw new IllegalStateException("Telefon bağlantısı giriş ister; \"telefon\" profilini \"kisisel\" ile birlikte kullanın");
        this.port = port;
        this.file = file.toAbsolutePath();
        if (Files.notExists(this.file)) create(this.file);
        var store = KeyStore.getInstance("PKCS12");
        try (var in = Files.newInputStream(this.file)) {
            store.load(in, STORE_PASSWORD.toCharArray());
        }
        code = code(store.getCertificate(ALIAS).getEncoded());
    }

    @Override
    public void customize(TomcatServletWebServerFactory server) {
        var connector = new Connector("org.apache.coyote.http11.Http11NioProtocol");
        connector.setPort(port);
        connector.setScheme("https");
        connector.setSecure(true);
        ((AbstractHttp11Protocol<?>) connector.getProtocolHandler()).setSSLEnabled(true);
        var tls = new SSLHostConfig();
        tls.setProtocols("TLSv1.2+TLSv1.3");
        var certificate = new SSLHostConfigCertificate(tls, SSLHostConfigCertificate.Type.EC);
        certificate.setCertificateKeystoreFile(file.toString());
        certificate.setCertificateKeystoreType("PKCS12");
        certificate.setCertificateKeystorePassword(STORE_PASSWORD);
        tls.addCertificate(certificate);
        connector.addSslHostConfig(tls);
        server.addAdditionalConnectors(connector);
    }

    @EventListener(ApplicationReadyEvent.class)
    void announce() throws SocketException {
        var addresses = NetworkInterface.networkInterfaces().flatMap(NetworkInterface::inetAddresses)
                .filter(a -> a instanceof Inet4Address && !a.isLoopbackAddress() && !a.isLinkLocalAddress())
                .map(a -> a.getHostAddress() + ":" + port).collect(Collectors.joining(" veya "));
        LoggerFactory.getLogger(PhoneConnection.class).warn("Telefondan bağlanmak için adres: {}, güvenlik kodu: {}",
                addresses.isEmpty() ? "ağ bağlantısı yok" : addresses, code);
    }

    /** Sertifikanın SHA-256 özetinin başı; Android ve iOS uygulamalarındaki serverCode aynı hesabı yapar. */
    static String code(byte[] certificate) throws GeneralSecurityException {
        var digest = MessageDigest.getInstance("SHA-256").digest(certificate);
        var bits = new BigInteger(1, Arrays.copyOf(digest, CODE_BYTES));
        var text = new StringBuilder();
        for (var shift = CODE_BYTES * 8 - 5; shift >= 0; shift -= 5) {
            text.append(CODE_LETTERS.charAt(bits.shiftRight(shift).intValue() & 31));
            if (shift % 20 == 0 && shift > 0) text.append('-');
        }
        return text.toString();
    }

    /**
     * Java'da sertifika üreten açık bir sınıf yoktur; JDK ile gelen keytool kullanılır. Bilgisayarın ağdaki adresi
     * değişebildiği için sertifikaya yazılmaz; telefon adrese değil güvenlik koduna bakar.
     */
    private static void create(Path file) throws IOException, InterruptedException {
        Files.createDirectories(file.getParent());
        // Geçici klasörü yalnız sahibi açabilir; anahtar hiçbir an başkasına görünmez.
        var folder = Files.createTempDirectory(file.getParent(), "telefon");
        var made = folder.resolve("telefon.p12");
        try {
            var keytool = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(), "-genkeypair",
                    "-alias", ALIAS, "-keyalg", "EC", "-groupname", "secp256r1", "-sigalg", "SHA256withECDSA", "-validity", "36500",
                    "-dname", "CN=Bakim Gunlugu", "-ext", "SAN=ip:127.0.0.1", "-storetype", "PKCS12", "-keystore", made.toString(), "-storepass", STORE_PASSWORD)
                    .redirectErrorStream(true).start();
            var output = new String(keytool.getInputStream().readAllBytes());
            if (keytool.waitFor() != 0) throw new IllegalStateException("Telefon bağlantısının sertifikası üretilemedi: " + output);
            if (Database.ownerOnly(made).length > 0) {
                Files.setPosixFilePermissions(made, PosixFilePermissions.fromString("rw-------"));
            }
            Files.move(made, file, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(made);
            Files.delete(folder);
        }
    }
}
