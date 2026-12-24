package org.bakimgunlugu;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Executors;
import org.slf4j.LoggerFactory;

/**
 * Kaynakları saatte en çok bir kez okur ve bellekte tutar; kaç kişi bakarsa baksın kaynağa giden istek artmaz.
 * Okunamayan kaynağın eski başlıkları kalır, kaynak `failed` içinde bildirilir.
 */
class News {
    static final Duration FRESH = Duration.ofHours(1);
    static final Duration RETRY = Duration.ofMinutes(10);
    /** Türü başına en çok bu kadar öğe gösterilir. */
    static final int SHOWN = 60;

    /** @param failed son okumada en az bir kaynağı yanıt vermeyen türler */
    record Headlines(List<NewsSource.Item> items, Set<NewsSource.Kind> failed) {}

    private static class Slot {
        List<NewsSource.Item> items = List.of();
        Instant next = Instant.MIN;
        boolean failed;
    }

    private final Map<NewsSource, Slot> slots = new LinkedHashMap<>();
    private final Clock clock;

    News(List<NewsSource> sources, Clock clock) {
        sources.forEach(s -> slots.put(s, new Slot()));
        this.clock = clock;
    }

    synchronized Headlines headlines() {
        var now = clock.instant();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            slots.forEach((source, slot) -> {
                if (!now.isBefore(slot.next)) pool.submit(() -> refresh(source, slot, now));
            });
        }
        var failed = new TreeSet<NewsSource.Kind>();
        var shown = new EnumMap<NewsSource.Kind, Integer>(NewsSource.Kind.class);
        var seen = new HashSet<String>();
        slots.forEach((source, slot) -> {
            if (slot.failed) failed.add(source.kind());
        });
        // Aynı ajans haberi onlarca sitede aynı başlıkla çıkar; en yenisi kalır.
        var items = slots.values().stream().flatMap(s -> s.items.stream()).sorted(Comparator.comparing(NewsSource.Item::at).reversed())
                .filter(i -> seen.add(i.url()) & seen.add(i.kind() + i.title().toLowerCase(Locale.ROOT)))
                .filter(i -> shown.merge(i.kind(), 1, Integer::sum) <= SHOWN).toList();
        return new Headlines(items, failed);
    }

    private static void refresh(NewsSource source, Slot slot, Instant now) {
        try {
            slot.items = source.read();
            slot.failed = false;
        } catch (IOException | RuntimeException e) {
            LoggerFactory.getLogger(News.class).warn("Haber kaynağı okunamadı: {}", source.getClass().getSimpleName(), e);
            slot.failed = true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            slot.failed = true;
        }
        slot.next = now.plus(slot.failed ? RETRY : FRESH);
    }
}
