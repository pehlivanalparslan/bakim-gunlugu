package org.bakimgunlugu;

import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Dosyaları günlüğün veritabanında tutar: ev bilgisayarında tek dosyayı yedeklemek yeter. */
@Component
class DatabaseDocumentStore implements DocumentStore {
    private final JdbcClient db;

    DatabaseDocumentStore(JdbcClient db) {
        this.db = db;
    }

    @Override
    public void put(String id, byte[] sealed) {
        db.sql("INSERT INTO sealed_document (id, payload) VALUES (:id, :payload) ON CONFLICT (id) DO UPDATE SET payload = excluded.payload")
                .param("id", id).param("payload", sealed).update();
    }

    @Override
    public Optional<byte[]> get(String id) {
        return db.sql("SELECT payload FROM sealed_document WHERE id = :id").param("id", id).query((row, n) -> row.getBytes("payload")).optional();
    }

    @Override
    public void delete(String id) {
        db.sql("DELETE FROM sealed_document WHERE id = :id").param("id", id).update();
    }
}
