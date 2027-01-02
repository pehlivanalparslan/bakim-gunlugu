package org.bakimgunlugu;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Kayıtların AES-256-GCM ile şifrelenmesi. Anahtar veritabanından ayrı durur (KeySource). */
@DiaryScoped
@Component
class Seal {
    private static final int KEY_BYTES = 32;
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    static final String KEY_CHECK = "key-check";

    private final SecureRandom random = new SecureRandom();
    private final SecretKeySpec key;

    @Autowired
    Seal(JdbcClient db, KeySource source) throws IOException {
        var empty = db.sql("SELECT (SELECT COUNT(*) FROM sealed_entry) + (SELECT COUNT(*) FROM sealed_glucose_day) + (SELECT COUNT(*) FROM sealed_setting) "
                + "+ (SELECT COUNT(*) FROM sealed_care) + (SELECT COUNT(*) FROM sealed_insulin_day) + (SELECT COUNT(*) FROM sealed_health) "
                + "+ (SELECT COUNT(*) FROM sealed_document) + (SELECT COUNT(*) FROM sealed_import_day) + (SELECT COUNT(*) FROM sealed_food) "
                + "+ (SELECT COUNT(*) FROM sealed_feed)")
                .query(Integer.class).single() == 0;
        var text = source.read().orElse(null);
        if (text == null) {
            // Yeni anahtar eski kayıtları açamaz; sessizce ikinci bir anahtarla devam edilmez.
            if (!empty) throw new IllegalStateException("Kayıtların şifre anahtarı bulunamadı: " + source.place() + ". Yedekten geri koyun.");
            text = newKey();
            source.create(text);
        }
        key = new SecretKeySpec(decode(text, source), "AES");
        checkKey(db, empty);
    }

    private Seal(byte[] key) {
        this.key = new SecretKeySpec(key, "AES");
    }

    /** Aynı anahtardan türetilen, yalnız `purpose` için kullanılan ikinci bir mühür. */
    Seal derived(String purpose) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getEncoded(), "HmacSHA256"));
            return new Seal(mac.doFinal(("bakim-gunlugu/" + purpose).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Anahtar türetilemedi", e);
        }
    }

    static String newKey() {
        var bytes = new byte[KEY_BYTES];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }

    private static byte[] decode(String text, KeySource source) {
        try {
            var bytes = Base64.getDecoder().decode(text.strip());
            if (bytes.length == KEY_BYTES) return bytes;
        } catch (IllegalArgumentException e) {
            // Neden eklenmez: ileti anahtarın bir parçasını içerebilir.
        }
        throw new IllegalStateException("Anahtar bozuk: " + source.place());
    }

    /** Yanlış anahtarla açılan sunucu hiç kayıt yazmasın diye boş veritabanına, yalnız doğru anahtarla açılan bir satır konur. */
    private void checkKey(JdbcClient db, boolean empty) {
        if (empty) {
            db.sql("INSERT INTO sealed_setting (id, payload) VALUES (:id, :payload) ON CONFLICT (id) DO NOTHING")
                    .param("id", KEY_CHECK).param("payload", close(KEY_CHECK, new byte[0])).update();
        }
        db.sql("SELECT payload FROM sealed_setting WHERE id = :id").param("id", KEY_CHECK)
                .query((row, n) -> open(KEY_CHECK, row.getBytes("payload"))).optional();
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
