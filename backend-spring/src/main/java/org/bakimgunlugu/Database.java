package org.bakimgunlugu;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermissions;
import java.sql.SQLException;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.flyway.autoconfigure.FlywayConfigurationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** Evde SQLite dosyası; `spring.datasource.url` verilirse Spring'in kurduğu PostgreSQL bağlantısı. */
@Configuration
class Database {
    /** SQLite klasörü oluşturmaz; dosya burada oluşturulur ki en baştan yalnız sahibi okuyabilsin. */
    @Bean
    @ConditionalOnExpression("'${spring.datasource.url:}'.isEmpty()")
    static DataSource dataSource(@Value("${diary.database}") Path file) throws IOException {
        var path = file.toAbsolutePath();
        Files.createDirectories(path.getParent());
        if (Files.notExists(path)) Files.createFile(path, ownerOnly(path));
        return new DriverManagerDataSource("jdbc:sqlite:" + path);
    }

    /** Tablolar iki veritabanı için aynı dosyalardadır (db/migration); yalnız ikili alanın adı değişir. */
    @Bean
    static FlywayConfigurationCustomizer blobType(DataSource source) {
        return flyway -> flyway.placeholders(Map.of("blob", isPostgres(source) ? "BYTEA" : "BLOB"));
    }

    private static boolean isPostgres(DataSource source) {
        try (var connection = source.getConnection()) {
            return "PostgreSQL".equals(connection.getMetaData().getDatabaseProductName());
        } catch (SQLException e) {
            throw new IllegalStateException("Veritabanına bağlanılamadı", e);
        }
    }

    /** Windows'ta POSIX izinleri yoktur; orada kullanıcı klasörünün kendi izinleri geçerlidir. */
    static FileAttribute<?>[] ownerOnly(Path file) {
        return file.getFileSystem().supportedFileAttributeViews().contains("posix")
                ? new FileAttribute<?>[] {PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))}
                : new FileAttribute<?>[0];
    }
}
