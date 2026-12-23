package org.bakimgunlugu;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@Configuration
class Database {
    /** SQLite dosyayı kendisi oluşturur ama klasörünü oluşturmaz. */
    @Bean
    static DataSource dataSource(@Value("${diary.database}") Path file) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        return new DriverManagerDataSource("jdbc:sqlite:" + file.toAbsolutePath());
    }
}
