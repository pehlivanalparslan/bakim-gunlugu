package org.bakimgunlugu;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.stereotype.Component;

/**
 * Seçili günlüğün tablolarına giden bağlantı. Her günlük PostgreSQL'de ayrı şemada, evde ayrı SQLite dosyasındadır; sorgular
 * başka günlüğün satırını adıyla bile isteyemez.
 * Spring bileşeni olarak DataSource türünde verilmez (Holder): oturumlar ve günlüklerin listesi sunucunun kendi veritabanındadır.
 */
class DiaryDataSource extends AbstractDataSource {
    static final String FOLDER = "gunlukler";

    @Component
    record Holder(DiaryDataSource source) {
        @Autowired
        Holder(DataSource main, CurrentDiary current, @Value("${diary.database}") Path file) {
            this(of(main, current, file));
        }
    }

    private final DataSource main;
    private final CurrentDiary current;
    private final Path folder;
    private final boolean postgres;
    /** Sunucunun kendi şeması; yeni şemaların adı bununla başlar ki aynı veritabanındaki iki kurulum karışmasın. */
    private final String home;

    /** Sunucu açılmadan, komut satırından (DiaryCopy, DiaryMove). file: evdeki sunucunun dosyası. */
    static DiaryDataSource of(DataSource main, CurrentDiary current, Path file) {
        return new DiaryDataSource(main, current, file.toAbsolutePath().resolveSibling(FOLDER));
    }

    private DiaryDataSource(DataSource main, CurrentDiary current, Path folder) {
        this.main = main;
        this.current = current;
        this.folder = folder;
        try (var connection = main.getConnection()) {
            postgres = Database.isPostgres(main);
            home = postgres ? connection.getSchema() : null;
        } catch (SQLException e) {
            throw new IllegalStateException("Veritabanına bağlanılamadı", e);
        }
    }

    @Override
    public Connection getConnection() throws SQLException {
        var diary = current.id();
        if (diary.equals(CurrentDiary.MAIN)) return main.getConnection();
        if (!postgres) return file(diary).getConnection();
        return inSchema(schema(diary));
    }

    /**
     * Bağlantı havuza kendi şemasına dönmüş olarak verilir; dönemediyse kapatılır. Havuz bunu kendisi yapmaz: sonraki istek
     * başka birinin günlüğünde kalmış bir bağlantı alırdı.
     */
    private Connection inSchema(String schema) throws SQLException {
        var connection = main.getConnection();
        try {
            connection.setSchema(schema);
        } catch (SQLException e) {
            giveBack(connection);
            throw e;
        }
        return (Connection) Proxy.newProxyInstance(DiaryDataSource.class.getClassLoader(), new Class<?>[] {Connection.class}, (proxy, method, args) -> {
            switch (method.getName()) {
                case "close" -> {
                    if (!connection.isClosed()) giveBack(connection);
                    return null;
                }
                case "equals" -> {
                    return proxy == args[0];
                }
                case "hashCode" -> {
                    return System.identityHashCode(proxy);
                }
                default -> {
                    try {
                        return method.invoke(connection, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                }
            }
        });
    }

    private void giveBack(Connection connection) throws SQLException {
        try {
            if (!connection.getAutoCommit()) {
                connection.rollback();
                connection.setAutoCommit(true);
            }
            connection.setSchema(home);
        } catch (SQLException e) {
            connection.abort(Runnable::run);
        } finally {
            connection.close();
        }
    }

    @Override
    public Connection getConnection(String username, String password) {
        throw new UnsupportedOperationException();
    }

    /** Tabloları kurar veya yeni sürüme taşır. */
    void prepare(String diary) {
        var flyway = Flyway.configure().baselineOnMigrate(true).baselineVersion("0");
        if (postgres) {
            var schema = schema(diary);
            execute("CREATE SCHEMA IF NOT EXISTS \"" + schema + "\"");
            flyway.dataSource(new AbstractDataSource() {
                @Override
                public Connection getConnection() throws SQLException {
                    return inSchema(schema);
                }

                @Override
                public Connection getConnection(String username, String password) {
                    throw new UnsupportedOperationException();
                }
            }).defaultSchema(schema);
        } else {
            create(path(diary));
            flyway.dataSource(file(diary));
        }
        Database.blobType(main).customize(flyway);
        Database.oneCopyAtATime(main).migrate(flyway.load());
    }

    /** Günlüğün bütün kayıtlarını geri dönüşsüz siler. */
    void drop(String diary) {
        if (diary.equals(CurrentDiary.MAIN)) throw new IllegalArgumentException("Sunucunun kendi günlüğü böyle silinmez");
        if (postgres) {
            execute("DROP SCHEMA IF EXISTS \"" + schema(diary) + "\" CASCADE");
            return;
        }
        try {
            Files.deleteIfExists(path(diary));
        } catch (IOException e) {
            throw new IllegalStateException("Günlük silinemedi", e);
        }
    }

    private void execute(String sql) {
        JdbcClient.create(main).sql(sql).update();
    }

    private String schema(String diary) {
        return schema(home, diary);
    }

    static String schema(String home, String diary) {
        return home + "_" + Diaries.checked(diary);
    }

    private Path path(String diary) {
        return folder.resolve(Diaries.checked(diary) + ".db");
    }

    private DataSource file(String diary) {
        var path = path(diary);
        // SQLite olmayan dosyayı kendisi açar; silinmiş günlük boş olarak geri gelmesin.
        if (Files.notExists(path)) throw new IllegalStateException("Günlüğün dosyası yok");
        return new DriverManagerDataSource("jdbc:sqlite:" + path);
    }

    private void create(Path path) {
        try {
            Files.createDirectories(folder);
            if (Files.notExists(path)) Files.createFile(path, Database.ownerOnly(path));
        } catch (IOException e) {
            throw new IllegalStateException("Günlüğün dosyası açılamadı", e);
        }
    }
}
