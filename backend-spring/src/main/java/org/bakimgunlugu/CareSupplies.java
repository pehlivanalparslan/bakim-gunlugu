package org.bakimgunlugu;

import static java.util.Comparator.comparing;
import static java.util.Comparator.naturalOrder;
import static java.util.Comparator.nullsLast;
import static org.bakimgunlugu.Texts.tr;
import static org.bakimgunlugu.Texts.trKey;
import static org.bakimgunlugu.Texts.trOf;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bakimgunlugu.CareModel.CareRecord;
import org.bakimgunlugu.CareModel.Stock;
import org.bakimgunlugu.CareModel.Supply;

/** Ev, okul ve çantadaki malzeme. Her kayıt tek yerdeki tek kutudur; aynı adet iki yerde sayılmaz. */
final class CareSupplies {
    private CareSupplies() {}

    /** Yer yazılmamış kayıt evde sayılır. */
    static final Map<String, String> PLACES = Map.of("home", trKey("Ev"), "school", trKey("Okul"), "bag", trKey("Çanta"), "other", trKey("Başka yer"));
    static final int LOW_STOCK_DAYS = 14;
    static final int NOTICE_DAYS = 30;
    private static final int LOW_STOCK_COUNT = 2;
    /** Bitiş tahmini için son 90 günde en az bu kadar değişim gerekir. */
    private static final int ENOUGH_CHANGES = 4;
    private static final Duration HISTORY = Duration.ofDays(90);
    /** Değişimler arası bundan uzunsa arada yazılmamış değişim vardır. */
    private static final int MISSED = 2;

    record Move(UUID newId, String to, Integer count) {
        void check() {
            CareInput.require(newId != null, tr("Yeni kaydın kimliği gerekli"));
            CareInput.require(to != null && PLACES.containsKey(to), tr("Malzemenin yeri geçersiz"));
            CareInput.require(CareInput.within(count, 1, 10_000), tr("Taşınacak adet en az 1 olmalı"));
        }
    }

    static CareRecord counted(CareRecord r, int count) {
        return new CareRecord(r.id(), r.kind(), r.at(), r.item(), null, null, null, null, r.name(), null, null, null, null, count, r.expires(), r.editable(), r.place(),
                null, null, null, null, null, null, null);
    }

    static CareRecord moved(CareRecord r, String id, Move move, Instant now) {
        return new CareRecord(id, r.kind(), CareRules.iso(now), r.item(), null, null, null, null, r.name(), null, null, null, null, move.count(), r.expires(), true,
                move.to(), null, null, null, null, null, null, null);
    }

    /**
     * Kayıt kimliğine göre kalan adet. Sayımdan sonraki her değişim tek bir kutudan düşer: değişimde yazılan yerden, yazılmadıysa
     * önce evdekinden ve son kullanma tarihi en yakın olandan.
     */
    static Map<String, Integer> remaining(List<CareRecord> records) {
        var supplies = records.stream().filter(r -> r.kind().equals("supply")).toList();
        var left = new HashMap<String, Integer>();
        supplies.forEach(s -> left.put(s.id(), s.count()));
        records.stream().filter(r -> r.kind().equals("change")).sorted(comparing(CareSupplies::at).thenComparing(CareRecord::id)).forEach(change ->
            supplies.stream()
                    .filter(s -> change.item().equals(s.item()) && at(change).isAfter(at(s)) && left.get(s.id()) > 0)
                    .filter(s -> change.place() == null || change.place().equals(place(s)))
                    .min(comparing((CareRecord s) -> !place(s).equals("home")).thenComparing(CareRecord::expires, nullsLast(naturalOrder()))
                            .thenComparing(CareSupplies::at).thenComparing(CareRecord::id))
                    .ifPresent(s -> left.merge(s.id(), -1, Integer::sum)));
        return left;
    }

    /** Aynı parçanın bütün kutularındaki adet; tarihi geçen kutu sayılmaz. Parçaya bağlı olmayan malzemede kendi adedi. */
    static int total(List<Supply> supplies, Supply supply) {
        if (supply.item() == null) return supply.remaining();
        return supplies.stream().filter(s -> supply.item().equals(s.item()) && !s.status().equals("expired")).mapToInt(Supply::remaining).sum();
    }

    static List<Supply> supplies(List<CareRecord> records, LocalDate today) {
        var left = remaining(records);
        var usable = new HashMap<String, Integer>();
        var boxes = records.stream().filter(r -> r.kind().equals("supply")).toList();
        boxes.stream().filter(r -> r.item() != null && !expired(r, today)).forEach(r -> usable.merge(r.item(), left.get(r.id()), Integer::sum));
        return boxes.stream().map(r -> {
            int remaining = left.get(r.id());
            var lasts = r.item() == null ? null : Care.lastChange(records, r.item()).map(CareRecord::lastsDays).orElse(null);
            var total = r.item() == null ? 0 : usable.getOrDefault(r.item(), 0);
            var low = lasts != null ? total * lasts < LOW_STOCK_DAYS : r.item() != null && total <= LOW_STOCK_COUNT;
            var status = expired(r, today) ? "expired" : remaining == 0 ? "out" : low ? "low"
                    : r.expires() != null && !r.expires().isAfter(today.plusDays(NOTICE_DAYS)) ? "expiring" : "ok";
            return new Supply(r.id(), r.name(), r.item(), remaining, lasts == null ? null : remaining * lasts, r.expires(), status, r.place());
        }).toList();
    }

    /** Stoğu izlenen her parçanın toplamı ve bitiş aralığı: kullanıcının yazdığı süre ile gerçekte ölçülen aralığın arası. */
    static List<Stock> stocks(List<CareRecord> records, List<Supply> supplies) {
        var result = new ArrayList<Stock>();
        Care.ITEMS.forEach((item, name) -> {
            var box = supplies.stream().filter(s -> item.equals(s.item())).findFirst();
            if (box.isEmpty()) return;
            var total = total(supplies, box.get());
            var changes = records.stream().filter(r -> r.kind().equals("change") && item.equals(r.item())).toList();
            var recent = changes.isEmpty() ? changes : changes.stream().filter(c -> at(c).isAfter(at(changes.getFirst()).minus(HISTORY))).toList();
            if (recent.size() < ENOUGH_CHANGES) {
                result.add(new Stock(item, trOf(name), total, null, null, tr("Tahmin yapılamıyor: son 90 günde en az {0} değişim kaydı gerekir, {1} kayıt var.", ENOUGH_CHANGES, recent.size())));
                return;
            }
            double planned = recent.getFirst().lastsDays();
            var gaps = new ArrayList<Double>();
            for (var i = 1; i < recent.size(); i++) gaps.add(Duration.between(at(recent.get(i)), at(recent.get(i - 1))).toMinutes() / 1440.0);
            if (gaps.stream().anyMatch(g -> g > MISSED * planned)) {
                result.add(new Stock(item, trOf(name), total, null, null, tr("Tahmin yapılamıyor: değişim kayıtlarında boşluk var.")));
                return;
            }
            var actual = gaps.stream().mapToDouble(Double::doubleValue).average().orElseThrow();
            var last = CareRules.day(recent.getFirst().at());
            // Takılı olan da süresi kadar kullanılır.
            result.add(new Stock(item, trOf(name), total, last.plusDays((long) ((total + 1) * Math.min(planned, actual))),
                    last.plusDays((long) Math.ceil((total + 1) * Math.max(planned, actual))), null));
        });
        return result;
    }

    private static boolean expired(CareRecord r, LocalDate today) {
        return r.expires() != null && r.expires().isBefore(today);
    }

    private static String place(CareRecord r) {
        return r.place() == null ? "home" : r.place();
    }

    private static Instant at(CareRecord r) {
        return CareRules.instant(r.at());
    }
}
