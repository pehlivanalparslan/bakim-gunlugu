package org.bakimgunlugu;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Set;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Kayıtların AES-256-GCM ile şifrelenmesi. Anahtar veritabanından ayrı bir dosyadadır. */
@Component
class Seal {
    private static final int KEY_BYTES = 32;
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecureRandom random = new SecureRandom();
    private final SecretKeySpec key;

    Seal(JdbcClient db, @Value("${diary.key-file}") Path file) throws IOException {
        var path = file.toAbsolutePath();
        if (Files.notExists(path)) {
            // Yeni anahtar eski kayıtları açamaz; sessizce ikinci bir anahtarla devam edilmez.
            if (db.sql("SELECT (SELECT COUNT(*) FROM sealed_entry) + (SELECT COUNT(*) FROM sealed_glucose_day) + (SELECT COUNT(*) FROM sealed_setting) "
                    + "+ (SELECT COUNT(*) FROM sealed_care) + (SELECT COUNT(*) FROM sealed_insulin_day) + (SELECT COUNT(*) FROM sealed_health)")
                    .query(Integer.class).single() > 0) {
                throw new IllegalStateException("Kayıtların şifre anahtarı bulunamadı: " + path + ". Yedekten geri koyun.");
            }
            create(path);
        }
        var bytes = Base64.getDecoder().decode(Files.readString(path).strip());
        if (bytes.length != KEY_BYTES) throw new IllegalStateException("Anahtar dosyası bozuk: " + path);
        key = new SecretKeySpec(bytes, "AES");
    }

    private void create(Path path) throws IOException {
        var bytes = new byte[KEY_BYTES];
        random.nextBytes(bytes);
        Files.createDirectories(path.getParent());
        var options = Set.of(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, StandardOpenOption.SYNC);
        try (var out = Files.newByteChannel(path, options, Database.ownerOnly(path))) {
            out.write(ByteBuffer.wrap(Base64.getEncoder().encode(bytes)));
        }
    }

    /** Aynı ad için hep aynı, anahtarsız tahmin edilemeyen satır kimliği. */
    String id(String name) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            // Şifreleme anahtarı başka işte doğrudan kullanılmaz; kimlikler için ondan ayrı bir anahtar türetilir.
            mac.init(new SecretKeySpec(key.getEncoded(), "HmacSHA256"));
            var derived = mac.doFinal("bakim-gunlugu/row-id".getBytes(StandardCharsets.UTF_8));
            mac.init(new SecretKeySpec(derived, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(name.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Satır kimliği üretilemedi", e);
        }
    }

    /** Kimlik de doğrulanır: şifreli içerik başka bir kayda taşınamaz. */
    byte[] close(String id, byte[] plain) {
        var nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        try {
            var sealed = cipher(Cipher.ENCRYPT_MODE, id, nonce).doFinal(plain);
            return ByteBuffer.allocate(NONCE_BYTES + sealed.length).put(nonce).put(sealed).array();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Kayıt şifrelenemedi", e);
        }
    }

    byte[] open(String id, byte[] sealed) {
        try {
            var nonce = Arrays.copyOf(sealed, NONCE_BYTES);
            return cipher(Cipher.DECRYPT_MODE, id, nonce).doFinal(sealed, NONCE_BYTES, sealed.length - NONCE_BYTES);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("Kayıt açılamadı: anahtar yanlış veya veritabanı bozuk", e);
        }
    }

    private Cipher cipher(int mode, String id, byte[] nonce) throws GeneralSecurityException {
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, nonce));
        cipher.updateAAD(id.getBytes(StandardCharsets.UTF_8));
        return cipher;
    }
}
