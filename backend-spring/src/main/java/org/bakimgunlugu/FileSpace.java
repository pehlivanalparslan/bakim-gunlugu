package org.bakimgunlugu;

import org.bakimgunlugu.HealthModel.FileInfo;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Günlükteki belgelerin ve öğün fotoğraflarının ortak alanı. HealthFile.SHARED değişikliği içinde okunmalıdır. */
@Component
class FileSpace {
    private final JdbcClient db;
    private final Seal seal;
    private final JsonMapper json;

    FileSpace(JdbcClient db, Seal seal, JsonMapper json) {
        this.db = db;
        this.seal = seal;
        this.json = json;
    }

    /** Yeniden gönderilen dosyanın eski boyu sayılmaz. */
    long usedExcept(String name) {
        return used("sealed_health_file", "document", HealthFile::fileName, name) + used("sealed_photo", "entry", MealPhotos::fileName, name);
    }

    private long used(String table, String owner, java.util.function.BinaryOperator<String> fileName, String except) {
        return db.sql("SELECT " + owner + ", id, info FROM " + table).query((row, n) -> {
            var name = fileName.apply(row.getString(owner), row.getString("id"));
            return name.equals(except) ? 0L : json.readValue(seal.open(name + "/info", row.getBytes("info")), FileInfo.class).bytes();
        }).list().stream().mapToLong(Long::longValue).sum();
    }
}
