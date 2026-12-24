package org.bakimgunlugu;

import java.util.function.LongFunction;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Aynı veritabanını kullanan sunucu kopyalarını eşgüdümler. Her konunun bir sayacı vardır: değişiklik sayacı kilitleyip
 * artırır, okuyan kopya sayaca bakıp belleğindekinin eskidiğini anlar.
 */
@Component
class SharedState {
    private final JdbcClient db;
    private final TransactionTemplate transaction;

    SharedState(JdbcClient db, TransactionTemplate transaction) {
        this.db = db;
        this.transaction = transaction;
    }

    long current(String subject) {
        return db.sql("SELECT revision FROM shared_state WHERE subject = :subject").param("subject", subject).query(Long.class).single();
    }

    /** Aynı konudaki değişiklikler bütün kopyalarda sırayla yapılır. `work`, değişiklikten önceki sayacı alır; hata verirse hiçbir şey yazılmaz. */
    <T> T change(String subject, LongFunction<T> work) {
        return transaction.execute(status -> {
            // Önce yazılır: satır kilitlenir, sonraki okumalar başka kopyanın bitmiş değişikliğini görür.
            var known = db.sql("UPDATE shared_state SET revision = revision + 1 WHERE subject = :subject").param("subject", subject).update();
            if (known != 1) throw new IllegalStateException("Bilinmeyen konu: " + subject);
            return work.apply(current(subject) - 1);
        });
    }
}
