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
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.LoggerFactory;

/**
 * Kaynakları saatte en çok bir kez okur ve bellekte tutar; kaç kişi bakarsa baksın kaynağa giden istek artmaz.
 * Okuma arka planda sürer: yavaş kaynak ekranı ve diğer kaynakları bekletmez, başlıkları sonraki açılışta görünür.
 * Okunamayan kaynağın eski başlıkları kalır, kaynak `failed` içinde bildirilir.
 */
class News {
    static final Duration FRESH = Duration.ofHours(1);
    static final Duration RETRY = Duration.ofMinutes(10);
    /** Ekran, süren okumaları en çok bu kadar bekler. */
    static final Duration WAIT = Duration.ofSeconds(4);
    /** Türü başına en çok bu kadar öğe gösterilir. */
    static final int SHOWN = 60;

    /** @param failed en az bir kaynağı yanıt vermeyen veya henüz okunan türler */
    record Headlines(List<NewsSource.Item> items, Set<NewsSource.Kind> failed) {}

    /** Alanları yalnız News kilidi altında okunur ve yazılır. */
    private static class Slot {
        List<NewsSource.Item> items = List.of();
        Instant next = Instant.MIN;
        boolean failed;
        /** Süren okuma; yoksa null. */
        CompletableFuture<Void> reading;
    }

    private final Map<NewsSource, Slot> slots = new LinkedHashMap<>();
    private final Clock clock;
    private final Duration wait;

    News(List<NewsSource> sources, Clock clock) {
        this(sources, clock, WAIT);
    }

    News(List<NewsSource> sources, Clock clock, Duration wait) {
        sources.forEach(s -> slots.put(s, new Slot()));
        this.clock = clock;
        this.wait = wait;
    }

    Headlines headlines() {
        // Kilit beklerken tutulmaz; okumayı bitiren kaynak sonucunu yazabilsin.
        var reading = CompletableFuture.allOf(start());
        try {
            reading.get(wait.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            // Yavaş kaynak arka planda sürer.
        } catch (ExecutionException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return collect();
    }

    private synchronized CompletableFuture<?>[] start() {
        var now = clock.instant();
        slots.forEach((source, slot) -> {
            if (slot.reading != null || now.isBefore(slot.next)) return;
            var reading = new CompletableFuture<Void>();
            slot.reading = reading;
            Thread.startVirtualThread(() -> {
                try {
                    refresh(source, slot);
                } finally {
                    reading.complete(null);
                }
            });
        });
        return slots.values().stream().map(s -> s.reading).filter(Objects::nonNull).toArray(CompletableFuture[]::new);
    }

    private synchronized Headlines collect() {
        var failed = new TreeSet<NewsSource.Kind>();
        var shown = new EnumMap<NewsSource.Kind, Integer>(NewsSource.Kind.class);
        var seen = new HashSet<String>();
        slots.forEach((source, slot) -> {
            if (slot.failed || slot.reading != null) failed.add(source.kind());
        });
        // Aynı ajans haberi onlarca sitede aynı başlıkla çıkar; en yenisi kalır.
        var items = slots.values().stream().flatMap(s -> s.items.stream()).sorted(Comparator.comparing(NewsSource.Item::at).reversed())
                .filter(i -> seen.add(i.url()) & seen.add(i.kind() + i.title().toLowerCase(Locale.ROOT)))
                .filter(i -> shown.merge(i.kind(), 1, Integer::sum) <= SHOWN).toList();
        return new Headlines(items, failed);
    }

    private void refresh(NewsSource source, Slot slot) {
        List<NewsSource.Item> items = null;
        try {
            items = source.read();
        } catch (IOException | RuntimeException e) {
            LoggerFactory.getLogger(News.class).warn("Haber kaynağı okunamadı: {}", source.getClass().getSimpleName(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            synchronized (this) {
                if (items != null) slot.items = items;
                slot.failed = items == null;
                slot.next = clock.instant().plus(slot.failed ? RETRY : FRESH);
                slot.reading = null;
            }
        }
    }
}
