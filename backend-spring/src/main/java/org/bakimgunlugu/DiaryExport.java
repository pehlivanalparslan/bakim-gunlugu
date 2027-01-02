package org.bakimgunlugu;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Günlüğün bütün kayıtları, şifresi açılmış olarak tek ZIP dosyasında: her tür için bir JSON dosyası ve yüklenen belgeler.
 * Yeni bir şifreli tablo buraya veya LEFT_OUT'a yazılmazsa test uyarır; kişi verisinin eksik indiğini bilmeden kalmaz.
 */
@Component
class DiaryExport {
    private interface Label {
        String of(ResultSet row) throws SQLException;
    }

    /** columns: satırın kimliği. sealed: şifreli sütun. label: şifrelenirken verilen ad. */
    private record Part(String file, String table, String columns, String sealed, Label label) {}

    private static final List<Part> PARTS = List.of(
            new Part("kayitlar", "sealed_entry", "id", "payload", row -> row.getString("id")),
            new Part("sensor-olcumleri", "sealed_glucose_day", "id", "payload", row -> row.getString("id")),
            new Part("pompa-kayitlari", "sealed_insulin_day", "id", "payload", row -> row.getString("id")),
            new Part("dosyadan-aktarilanlar", "sealed_import_day", "id", "payload", row -> row.getString("id")),
            new Part("bakim", "sealed_care", "id", "payload", row -> "care/" + row.getString("id")),
            new Part("saglik", "sealed_health", "id", "payload", row -> "health/" + row.getString("id")),
            new Part("belge-dosyalari", "sealed_health_file", "document, id", "info", row -> "health-file/" + row.getString("document") + "/" + row.getString("id") + "/info"),
            new Part("besinler", "sealed_food", "id", "payload", row -> "food/" + row.getString("id")),
            new Part("aile-akisi", "sealed_feed", "id", "payload", row -> "feed/" + row.getString("id")),
            new Part("ogun-fotograflari", "sealed_photo", "entry, id", "info", row -> MealPhotos.fileName(row.getString("entry"), row.getString("id")) + "/info"),
            new Part("akis-bildirimleri", "sealed_feed_choice", "person", "payload", row -> "feed-choice/" + row.getString("person")),
            new Part("ayarlar", "sealed_setting", "id", "payload", row -> row.getString("id")),
            new Part("bakim-gorevleri", "sealed_task", "id", "payload", row -> "task/" + row.getString("id")),
            new Part("gorev-okunma", "sealed_task_read", "task, person", "payload", row -> "task-read/" + row.getString("task") + "/" + row.getString("person")),
            new Part("randevular", "sealed_appointment", "id", "payload", row -> "appointment/" + row.getString("id")),
            new Part("paylasim", "sealed_member", "id", "payload", row -> "member/" + row.getString("id")),
            new Part("erisim-gecmisi", "sealed_access", "id", "payload", row -> "access/" + row.getString("id")));

    /** Dosyaya konmayanlar ve nedeni. */
    static final Map<String, String> LEFT_OUT = Map.of(
            "sealed_document", "belgelerin kendisi; ayrıca dosya olarak konur",
            "sealed_phone", "telefonun bildirim anahtarı",
            "sealed_screen", "ekranın anahtarı",
            "sealed_attention", "birkaç saatte silinen haber",
            "live_push", "sensör hesabının şifresi");

    private static final Map<String, String> ENDINGS = Map.of("image/jpeg", ".jpg", "image/png", ".png", "application/pdf", ".pdf");

    private static final String ABOUT = """
            Bu dosyada günlüğün bütün kayıtları şifresiz durur. Kimseyle paylaşmayacağınız bir yerde saklayın.

            Her .json dosyası bir kayıt türüdür. "belgeler" klasöründe yüklediğiniz belgeler vardır; hangisinin ne olduğu belge-dosyalari.json ve saglik.json içindedir.
            "ogun-fotograflari" klasöründeki her klasörün adı, kayitlar.json içindeki öğünün kimliğidir.
            Şifreler, sensör hesabının girişi, telefonların ve ekranların anahtarları güvenlik için konmaz.
            """;

    private final JdbcClient db;
    private final Seal seal;
    private final JsonMapper json;
    private final HealthFile health;
    private final MealPhotos photos;
    private final Clock clock;

    DiaryExport(JdbcClient db, Seal seal, JsonMapper json, HealthFile health, MealPhotos photos, Clock clock) {
        this.db = db;
        this.seal = seal;
        this.json = json;
        this.health = health;
        this.photos = photos;
        this.clock = clock;
    }

    static List<String> tables() {
        return PARTS.stream().map(Part::table).toList();
    }

    String fileName() {
        return "gunluk-" + clock.instant().atOffset(CareRules.TURKEY).toLocalDate() + ".zip";
    }

    /** Kayıtlar sırayla yazılır; bütün günlük belleğe alınmaz. */
    void write(OutputStream out) throws IOException {
        var zip = new ZipOutputStream(out, StandardCharsets.UTF_8);
        entry(zip, "OKUYUN.txt", ABOUT.getBytes(StandardCharsets.UTF_8));
        try {
            for (var part : PARTS) write(zip, part);
            for (var file : db.sql("SELECT document, id FROM sealed_health_file ORDER BY document, id").query((row, n) -> List.of(row.getString("document"), row.getString("id"))).list()) {
                var content = health.file(UUID.fromString(file.get(0)), UUID.fromString(file.get(1)));
                if (content.isPresent()) entry(zip, "belgeler/" + file.get(0) + "/" + file.get(1) + ENDINGS.getOrDefault(content.get().type(), ""), content.get().bytes());
            }
            for (var file : db.sql("SELECT entry, id FROM sealed_photo ORDER BY entry, id").query((row, n) -> List.of(row.getString("entry"), row.getString("id"))).list()) {
                var content = photos.photo(UUID.fromString(file.get(0)), UUID.fromString(file.get(1)));
                if (content.isPresent()) entry(zip, "ogun-fotograflari/" + file.get(0) + "/" + file.get(1) + ".jpg", content.get());
            }
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
        zip.finish();
    }

    private void write(ZipOutputStream zip, Part part) throws IOException {
        zip.putNextEntry(new ZipEntry(part.file() + ".json"));
        text(zip, "{\"at\":\"" + CareRules.iso(clock.instant().truncatedTo(ChronoUnit.SECONDS)) + "\",\"records\":[");
        var first = new boolean[] {true};
        db.sql("SELECT " + part.columns() + ", " + part.sealed() + " FROM " + part.table() + " ORDER BY " + part.columns()).query(row -> {
            if (id(row, part).equals(Seal.KEY_CHECK)) return;
            try {
                text(zip, (first[0] ? "\n" : ",\n") + "{\"id\":");
                first[0] = false;
                zip.write(json.writeValueAsBytes(id(row, part)));
                text(zip, ",\"record\":");
                zip.write(seal.open(part.label().of(row), row.getBytes(part.sealed())));
                text(zip, "}");
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        text(zip, "\n]}\n");
        zip.closeEntry();
    }

    private static String id(ResultSet row, Part part) throws SQLException {
        var id = new StringBuilder();
        for (var column : part.columns().split(", ")) id.append(id.isEmpty() ? "" : "/").append(row.getString(column));
        return id.toString();
    }

    private static void entry(ZipOutputStream zip, String name, byte[] bytes) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(bytes);
        zip.closeEntry();
    }

    private static void text(OutputStream out, String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.UTF_8));
    }
}
