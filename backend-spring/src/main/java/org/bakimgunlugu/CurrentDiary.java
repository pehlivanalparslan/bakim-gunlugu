package org.bakimgunlugu;

import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * İşin hangi günlükte yapıldığı. Sunucuda birden çok günlük varsa (`diary.many`) seçilmeden hiçbir kayda ulaşılamaz: unutulan bir seçim
 * başka birinin günlüğünü açmaz, hata verir. Yeni iş parçacığına geçmez; orada yeniden seçilir.
 */
@Component
class CurrentDiary {
    /** Sunucunun kendi veritabanındaki günlük. Tek günlüklü sunucuda hep budur. */
    static final String MAIN = "ana";

    private final ThreadLocal<String> chosen = new ThreadLocal<>();
    private final boolean many;

    CurrentDiary(@Value("${diary.many}") boolean many) {
        this.many = many;
    }

    boolean many() {
        return many;
    }

    String id() {
        var id = chosen.get();
        if (id != null) return id;
        if (many) throw new IllegalStateException("Günlük seçilmeden kayda ulaşılamaz");
        return MAIN;
    }

    <T> T in(String id, Supplier<T> work) {
        var before = chosen.get();
        // Açık işlemin bağlantısı eski günlüğündür; yeni günlüğün yazdığı oraya giderdi.
        if (TransactionSynchronizationManager.isActualTransactionActive() && !id.equals(before == null && !many ? MAIN : before)) {
            throw new IllegalStateException("Veritabanı işlemi sürerken günlük değiştirilemez");
        }
        chosen.set(id);
        try {
            return work.get();
        } finally {
            if (before == null) chosen.remove();
            else chosen.set(before);
        }
    }

    void run(String id, Runnable work) {
        in(id, () -> {
            work.run();
            return null;
        });
    }
}
