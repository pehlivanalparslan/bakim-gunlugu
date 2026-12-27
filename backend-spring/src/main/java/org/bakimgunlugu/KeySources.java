package org.bakimgunlugu;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Scope;

/** Evde anahtar bir dosyadadır; bulutta gizli bilgi kasasından ayar olarak gelir. */
@Configuration
class KeySources {
    /** Sunucunun kendi günlüğü sunucunun anahtarıyla, sonradan açılanlar kendi anahtarlarıyla şifrelenir. */
    @Bean
    @Scope(DiaryScope.NAME)
    static KeySource keySource(CurrentDiary current, Diaries diaries, @Value("${diary.key}") String key, @Value("${diary.key-file}") Path file, Mode mode) {
        if (!current.id().equals(CurrentDiary.MAIN)) return new Given(diaries.key(current.id()));
        // Konteynerin diski geçicidir: orada üretilen anahtar kaybolur, kayıtlar bir daha açılamazdı.
        return mode.behindProxy() || !key.isBlank() ? new Given(key) : new InFile(file.toAbsolutePath());
    }

    /** Record değildir: anahtar toString ile yazılmasın. */
    static final class Given implements KeySource {
        private final String key;

        Given(String key) {
            this.key = key;
        }

        @Override
        public Optional<String> read() {
            return Optional.of(key).filter(k -> !k.isBlank());
        }

        @Override
        public void create(String created) {
            throw new IllegalStateException("Kayıtların şifre anahtarı verilmedi (" + place() + ")");
        }

        @Override
        public String place() {
            return "diary.key ayarı";
        }
    }

    record InFile(Path file) implements KeySource {
        @Override
        public Optional<String> read() throws IOException {
            return Files.exists(file) ? Optional.of(Files.readString(file)) : Optional.empty();
        }

        @Override
        public void create(String key) throws IOException {
            Files.createDirectories(file.getParent());
            var options = Set.of(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, StandardOpenOption.SYNC);
            try (var out = Files.newByteChannel(file, options, Database.ownerOnly(file))) {
                out.write(ByteBuffer.wrap(key.getBytes(StandardCharsets.US_ASCII)));
            }
        }

        @Override
        public String place() {
            return file.toString();
        }
    }
}
