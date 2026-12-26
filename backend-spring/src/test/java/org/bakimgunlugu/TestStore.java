package org.bakimgunlugu;

import java.nio.file.Path;
import org.flywaydb.core.Flyway;
import org.springframework.boot.flyway.autoconfigure.FlywayConfigurationCustomizer;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Sunucu başlatmadan, klasördeki gerçek SQLite dosyası üzerinde çalışan depolar. */
record TestStore(JdbcClient db, Seal seal, JsonMapper json, TransactionTemplate transaction) {
    static TestStore open(Path folder) throws Exception {
        var source = Database.dataSource(folder.resolve("gunluk.db"));
        var flyway = Flyway.configure().dataSource(source).baselineOnMigrate(true).baselineVersion("0");
        FlywayConfigurationCustomizer blob = Database.blobType(source);
        blob.customize(flyway);
        flyway.load().migrate();
        var db = JdbcClient.create(source);
        return new TestStore(db, new Seal(db, new KeySources.InFile(folder.resolve("gunluk.key"))), JsonMapper.builder().build(),
                new TransactionTemplate(new JdbcTransactionManager(source)));
    }

    Entries entries() {
        return new Entries(db, seal, json);
    }

    PumpEvents pumpEvents() {
        return new PumpEvents(db, seal, json, transaction);
    }

    Diary diary(String oldFile) throws Exception {
        return new Diary(json, entries(), pumpEvents(), new ImportedRecords(db, seal, json), new Settings(db, seal, json), new SharedState(db, transaction), new Mode(false, false), oldFile);
    }
}
