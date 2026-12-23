package org.bakimgunlugu;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermissions;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@Configuration
class Database {
    /** SQLite klasörü oluşturmaz; dosya burada oluşturulur ki en baştan yalnız sahibi okuyabilsin. */
    @Bean
    static DataSource dataSource(@Value("${diary.database}") Path file) throws IOException {
        var path = file.toAbsolutePath();
        Files.createDirectories(path.getParent());
        if (Files.notExists(path)) Files.createFile(path, ownerOnly(path));
        return new DriverManagerDataSource("jdbc:sqlite:" + path);
    }

    /** Windows'ta POSIX izinleri yoktur; orada kullanıcı klasörünün kendi izinleri geçerlidir. */
    static FileAttribute<?>[] ownerOnly(Path file) {
        return file.getFileSystem().supportedFileAttributeViews().contains("posix")
                ? new FileAttribute<?>[] {PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))}
                : new FileAttribute<?>[0];
    }
}
