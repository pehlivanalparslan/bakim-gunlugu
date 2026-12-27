package org.bakimgunlugu;

import ch.qos.logback.classic.Level;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.flywaydb.core.Flyway;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.util.FileSystemUtils;

/**
 * Günlüğü ev bilgisayarındaki SQLite dosyası ile buluttaki PostgreSQL arasında kopyalar; yedek almak ve yedekten dönmek de aynı iştir.
 * <pre>java -jar backend-spring-0.1.0.jar kopyala KAYNAK HEDEF</pre>
 * Kaynak ve hedef "bulut" (DATABASE_URL, DATABASE_USER, DATABASE_PASSWORD), bir dosya veya hedefte bir klasördür; klasörde tarihli dosya açılır, sonu / ise klasör yoksa oluşturulur.
 * Birden çok günlüklü sunucuda bütün günlükler birlikte kopyalanır; tek bir günlüğü böyle bir sunucuya eklemek DiaryMove'un işidir.
 * Kaynağı değiştirmez, dolu hedefe yazmaz. Kayıtlar şifreli kopyalanır; yeni yer de aynı DIARY_KEY ile açılır.
 */
final class DiaryCopy {
    static final String COMMAND = "kopyala";
    static final String CLOUD = "bulut";
    /** Giriş yapılmış oturumlar taşınmaz; kişiler yeni yerde yeniden girer. */
    private static final Set<String> SKIPPED = Set.of("flyway_schema_history", Diaries.HISTORY, "spring_session", "spring_session_attributes");
    /** Tablolar kurulurken veya sunucu ilk açılırken içine satır konanlar; günlüğün dolu olduğunu göstermezler. */
    private static final Set<String> SEEDED = Set.of("shared_state", "account_attempts", "member_attempts", "screen_attempts", "sealed_setting");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm", Locale.ROOT);

    private final Map<String, String> settings;

    DiaryCopy(Map<String, String> settings) {
        this.settings = settings;
    }

    static int run(String... places) {
        ((ch.qos.logback.classic.Logger) LoggerFactory.getLogger("ROOT")).setLevel(Level.WARN);
        if (places.length != 2) {
            System.err.println("Kullanım: kopyala KAYNAK HEDEF. İkisi de \"bulut\", bir dosya veya (hedefte) bir klasör olabilir.");
            return 2;
        }
        try {
            System.out.println(new DiaryCopy(System.getenv()).copy(places[0], places[1]));
            return 0;
        } catch (IllegalStateException e) {
            System.err.println("Kopyalanmadı: " + e.getMessage());
        } catch (SQLException e) {
            // İleti kayıttan parça içerebilir; yalnız kodu yazılır.
            System.err.println("Kopyalanmadı: veritabanı hatası " + e.getSQLState());
        } catch (IOException | RuntimeException e) {
            System.err.println("Kopyalanmadı: " + e.getClass().getSimpleName());
        }
        return 1;
    }

    /** Kopyanın özetini döndürür; bir şey uyuşmazsa hedefte hiçbir kayıt kalmaz. */
    String copy(String from, String to) throws SQLException, IOException {
        if (from.equals(to)) throw new IllegalStateException("kaynak ile hedef aynı");
        if (!from.equals(CLOUD) && !Files.isRegularFile(Path.of(from))) throw new IllegalStateException("kaynak dosya yok: " + from);
        if (to.equals(CLOUD)) return copyAll(from, CLOUD, CLOUD);
        var target = Path.of(to);
        if (to.endsWith("/")) Files.createDirectories(target);
        if (Files.isDirectory(target)) {
            var name = "gunluk-" + STAMP.format(ZonedDateTime.now(ZoneOffset.UTC));
            // Birden çok günlüklü sunucu birden çok dosyadır; her yedek kendi klasöründe durur.
            target = isShared(from) ? target.resolve(name).resolve("gunluk.db") : target.resolve(name + ".db");
        }
        var diaries = target.toAbsolutePath().resolveSibling(DiaryDataSource.FOLDER);
        if (Files.exists(target)) throw new IllegalStateException("hedef dosya zaten var: " + target);
        // Yarım dosya yedek sanılmasın: başka yerde tamamlanır, sonra yerine konur.
        var folder = Files.createTempDirectory("gunluk");
        var draft = folder.resolve("gunluk.db");
        try {
            Files.createFile(draft, Database.ownerOnly(draft));
            var summary = copyAll(from, draft.toString(), target.toString());
            var parts = folder.resolve(DiaryDataSource.FOLDER);
            if (Files.exists(parts)) {
                if (Files.exists(diaries)) throw new IllegalStateException("hedefte başka günlükler var: " + diaries);
                Files.createDirectories(diaries);
                try (var files = Files.list(parts)) {
                    for (var file : files.toList()) Files.copy(file, diaries.resolve(file.getFileName()));
                }
            }
            // En son bu konur: bu dosya varsa yedek tamdır.
            Files.createDirectories(target.toAbsolutePath().getParent());
            Files.copy(draft, target);
            return summary;
        } finally {
            FileSystemUtils.deleteRecursively(folder);
        }
    }

    private boolean isShared(String from) throws SQLException {
        try (var source = connect(database(from, true), from)) {
            return tables(source).contains("server_diary");
        }
    }

    /** Sunucunun kendi tabloları ve, birden çok günlük varsa, her günlüğünkiler. */
    private String copyAll(String from, String to, String name) throws SQLException {
        var target = database(to, false);
        try (var source = connect(database(from, true), from); var out = connect(target, name)) {
            source.setAutoCommit(false);
            // Sunucu bu sırada yazsa da bütün tablolar ve günlükler aynı andan okunur.
            if (from.equals(CLOUD)) {
                source.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
                source.setReadOnly(true);
            }
            var shared = tables(source).contains("server_diary");
            var owner = shared ? "server_person" : "account";
            if (!tables(source).contains(owner) || count(source, owner) == 0) throw new IllegalStateException("kaynakta kurulmuş bir günlük yok");
            var flyway = Flyway.configure().dataSource(target).baselineOnMigrate(true).baselineVersion("0");
            Database.blobType(target).customize(flyway);
            Database.oneCopyAtATime(target).migrate(flyway.load());
            if (shared) Diaries.prepareServer(target);
            var tables = sameTables(source, out);
            requireEmpty(out, tables);
            var current = new CurrentDiary(shared);
            var diaries = DiaryDataSource.of(target, current, Path.of(to.equals(CLOUD) ? "." : to));
            var made = new ArrayList<String>();
            out.setAutoCommit(false);
            try {
                var rows = 0L;
                for (var table : tables) rows += copyTable(source, out, table);
                checkKey(out);
                for (var diary : shared ? ids(source) : List.<String>of()) {
                    diaries.prepare(diary);
                    try (var one = target(current, diary, diaries)) {
                        requireEmpty(one, tables(one));
                    }
                    made.add(diary);
                    rows += copyDiary(source, from, diary, current, diaries);
                }
                // Günlüklerin listesi en son yazılır: yarıda kalan kopya hiçbir günlüğü göstermez.
                out.commit();
                return "Kopyalandı ve karşılaştırıldı: " + (shared ? made.size() + " günlük, " : tables.size() + " tablo, ") + rows + " satır. Yeri: " + name;
            } catch (SQLException | RuntimeException e) {
                out.rollback();
                // Boş oldukları yukarıda denetlendi; içlerinde yalnız bu kopyanın yazdıkları vardır.
                made.forEach(diaries::drop);
                throw e;
            } finally {
                source.rollback();
            }
        }
    }

    private long copyDiary(Connection source, String from, String diary, CurrentDiary current, DiaryDataSource diaries) throws SQLException {
        // Kaynağın bağlantısı aynı kalır ki bütün günlükler aynı andan okunsun; evde her günlük ayrı dosyadır.
        var home = source.getSchema();
        var file = from.equals(CLOUD) ? null : Path.of(from).toAbsolutePath().resolveSibling(DiaryDataSource.FOLDER).resolve(diary + ".db");
        if (file != null && !Files.isRegularFile(file)) throw new IllegalStateException("günlüğün dosyası yok: " + file);
        var own = file == null ? source : connect(database(file.toString(), true), file.toString());
        try (var out = target(current, diary, diaries)) {
            if (file == null) source.setSchema(DiaryDataSource.schema(home, diary));
            out.setAutoCommit(false);
            var rows = 0L;
            for (var table : sameTables(own, out)) rows += copyTable(own, out, table);
            out.commit();
            return rows;
        } finally {
            if (file == null) source.setSchema(home);
            else own.close();
        }
    }

    private static void requireEmpty(Connection target, Set<String> tables) throws SQLException {
        for (var table : tables) {
            if (!SEEDED.contains(table) && count(target, table) > 0) throw new IllegalStateException("hedefte kayıt var (" + table + "). Boş bir veritabanı verin");
        }
        if (count(target, "sealed_setting") > 1) throw new IllegalStateException("hedefte kayıt var (sealed_setting). Boş bir veritabanı verin");
    }

    static Connection target(CurrentDiary current, String diary, DiaryDataSource diaries) {
        return current.in(diary, () -> {
            try {
                return diaries.getConnection();
            } catch (SQLException e) {
                throw new IllegalStateException("günlüğün yeni yerine bağlanılamadı", e);
            }
        });
    }

    private static List<String> ids(Connection connection) throws SQLException {
        try (var statement = connection.createStatement(); var rows = statement.executeQuery("SELECT id FROM server_diary ORDER BY id")) {
            var ids = new ArrayList<String>();
            while (rows.next()) ids.add(Diaries.checked(rows.getString(1)));
            return ids;
        }
    }

    /** İki tarafın ortak tabloları; sürümleri farklıysa kopyalanmaz. */
    static Set<String> sameTables(Connection source, Connection target) throws SQLException {
        var tables = tables(target);
        if (!versions(source, "flyway_schema_history").equals(versions(target, "flyway_schema_history")) || !versions(source, Diaries.HISTORY).equals(versions(target, Diaries.HISTORY))
                || !tables(source).equals(tables)) {
            throw new IllegalStateException("kaynağın tabloları bu sürümle aynı değil. Kaynaktaki sunucuyu bu sürümle bir kez açıp kapatın");
        }
        return tables;
    }

    static long copyTable(Connection source, Connection target, String table) throws SQLException {
        try (var clear = target.createStatement()) {
            clear.executeUpdate("DELETE FROM " + table);
        }
        var columns = columns(target, table);
        var read = "SELECT " + String.join(", ", columns) + " FROM " + table;
        var write = "INSERT INTO " + table + " (" + String.join(", ", columns) + ") VALUES (" + String.join(", ", Collections.nCopies(columns.size(), "?")) + ")";
        var taken = new Sum();
        try (var in = stream(source, read); var rows = in.executeQuery(); var out = target.prepareStatement(write)) {
            while (rows.next()) {
                taken.add(rows, columns.size());
                for (var i = 1; i <= columns.size(); i++) out.setObject(i, rows.getObject(i));
                out.executeUpdate();
            }
        }
        var written = new Sum();
        try (var in = stream(target, read); var rows = in.executeQuery()) {
            while (rows.next()) written.add(rows, columns.size());
        }
        if (!taken.equals(written)) throw new IllegalStateException("kopya kaynakla aynı değil (" + table + ")");
        return taken.rows;
    }

    /** Belgeler büyük olabilir; hepsi birden belleğe alınmaz. */
    private static PreparedStatement stream(Connection connection, String sql) throws SQLException {
        var statement = connection.prepareStatement(sql);
        statement.setFetchSize(10);
        return statement;
    }

    /** Yanlış anahtarla taşınan günlük yeni yerde açılmaz; bu, eskisi silinmeden anlaşılsın. Yedek alırken anahtar gerekmez. */
    private void checkKey(Connection target) {
        var key = settings.getOrDefault("DIARY_KEY", "");
        if (key.isBlank()) return;
        try {
            new Seal(JdbcClient.create(new SingleConnectionDataSource(target, true)), new KeySources.Given(key));
        } catch (IOException e) {
            throw new IllegalStateException("anahtar okunamadı");
        } catch (IllegalStateException e) {
            throw new IllegalStateException("DIARY_KEY bu günlüğün anahtarı değil");
        }
    }

    DriverManagerDataSource database(String place, boolean readOnly) {
        if (!place.equals(CLOUD)) {
            var file = new DriverManagerDataSource("jdbc:sqlite:" + Path.of(place).toAbsolutePath());
            var properties = new Properties();
            // SQLITE_OPEN_READONLY
            if (readOnly) properties.setProperty("open_mode", "1");
            file.setConnectionProperties(properties);
            return file;
        }
        var url = settings.getOrDefault("DATABASE_URL", "");
        if (!url.startsWith("jdbc:postgresql:")) throw new IllegalStateException("DATABASE_URL verilmedi (jdbc:postgresql://...)");
        return new DriverManagerDataSource(url, settings.get("DATABASE_USER"), settings.get("DATABASE_PASSWORD"));
    }

    static Connection connect(DriverManagerDataSource source, String name) {
        try {
            return source.getConnection();
        } catch (SQLException e) {
            throw new IllegalStateException(name + " veritabanına bağlanılamadı: " + e.getMessage());
        }
    }

    static Set<String> tables(Connection connection) throws SQLException {
        var tables = new TreeSet<String>();
        try (var rows = connection.getMetaData().getTables(connection.getCatalog(), connection.getSchema(), null, new String[] {"TABLE"})) {
            while (rows.next()) tables.add(rows.getString("TABLE_NAME").toLowerCase(Locale.ROOT));
        }
        tables.removeAll(SKIPPED);
        tables.removeIf(t -> t.startsWith("sqlite_"));
        return tables;
    }

    private static List<String> columns(Connection connection, String table) throws SQLException {
        try (var statement = connection.createStatement(); var rows = statement.executeQuery("SELECT * FROM " + table + " WHERE 1 = 0")) {
            var about = rows.getMetaData();
            var names = new TreeMap<Integer, String>();
            for (var i = 1; i <= about.getColumnCount(); i++) names.put(i, about.getColumnName(i));
            return List.copyOf(names.values());
        }
    }

    static long count(Connection connection, String table) throws SQLException {
        try (var statement = connection.createStatement(); var rows = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
            rows.next();
            return rows.getLong(1);
        }
    }

    /** Flyway'den önce kurulmuş günlükte tablo yoktur; o zaman boştur. */
    static Set<String> versions(Connection connection, String history) throws SQLException {
        try (var rows = connection.getMetaData().getTables(connection.getCatalog(), connection.getSchema(), history, null)) {
            if (!rows.next()) return Set.of();
        }
        try (var statement = connection.createStatement(); var rows = statement.executeQuery("SELECT version FROM " + history + " WHERE success")) {
            var versions = new TreeSet<String>();
            while (rows.next()) versions.add(String.valueOf(rows.getString(1)));
            return versions.stream().filter(v -> !v.equals("0")).collect(Collectors.toSet());
        }
    }

    /** Satırların sırasından bağımsız özeti; iki veritabanı satırları farklı sırayla verebilir. */
    private static final class Sum {
        private final byte[] total = new byte[32];
        private long rows;

        void add(ResultSet row, int columns) throws SQLException {
            try {
                var digest = MessageDigest.getInstance("SHA-256");
                for (var i = 1; i <= columns; i++) {
                    var value = row.getObject(i);
                    var bytes = value instanceof byte[] b ? b : String.valueOf(value).getBytes(StandardCharsets.UTF_8);
                    digest.update((value == null ? "yok" : String.valueOf(bytes.length)).getBytes(StandardCharsets.UTF_8));
                    digest.update((byte) ':');
                    if (value != null) digest.update(bytes);
                }
                var one = digest.digest();
                for (var i = 0; i < total.length; i++) total[i] += one[i];
                rows++;
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException("özet alınamadı", e);
            }
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Sum sum && sum.rows == rows && MessageDigest.isEqual(sum.total, total);
        }

        @Override
        public int hashCode() {
            return Long.hashCode(rows);
        }
    }
}
