package org.bakimgunlugu;

import static java.util.Comparator.comparing;
import static org.bakimgunlugu.Texts.trKey;
import static org.bakimgunlugu.Texts.trOf;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bakimgunlugu.CareModel.CareRecord;
import org.bakimgunlugu.CareModel.Supply;
import org.bakimgunlugu.CareModel.Trip;
import org.bakimgunlugu.CareModel.TripItem;

/**
 * Seyahat hazırlık listesi. Gereken adet kullanım süresinden hesaplanır ve iki katı yazılır; ilaç ve malzemeyi iki kat ve el
 * bagajında taşımak CDC önerisidir (https://www.cdc.gov/diabetes/about/tips-for-traveling-with-diabetes.html). İnsülin miktarı hesaplanmaz.
 */
final class Trips {
    private Trips() {}

    private static final Map<String, String> OTHERS = new LinkedHashMap<>();

    static {
        OTHERS.put("insulin", trKey("İnsülin: gerekeceğini düşündüğünüzün iki katı"));
        OTHERS.put("pen", trKey("Pompa bozulursa kalem ve iğne ucu, yanında yazılı kalem dozu planı"));
        OTHERS.put("meter", trKey("Yedek şeker ölçüm cihazı, çubuk ve parmak delici"));
        OTHERS.put("ketone", trKey("Keton ölçüm çubuğu"));
        OTHERS.put("sugar", trKey("Hızlı şeker ve atıştırmalık"));
        OTHERS.put("glucagon", trKey("Glukagon; yanınızdaki kişi yerini ve kullanımını bilsin"));
        OTHERS.put("cooler", trKey("İnsülin için soğutucu çanta; insülin buza değmesin, sıcak arabada kalmasın"));
        OTHERS.put("cabin", trKey("Uçakta insülin ve malzeme el bagajında; bagaja verilen insülin donabilir"));
        OTHERS.put("letter", trKey("Doktor raporu ve reçeteler"));
        OTHERS.put("charger", trKey("Telefon, alıcı ve pompa için şarj aleti, kablo ve pil"));
        OTHERS.put("card", trKey("Acil durum kartının güncel çıktısı"));
        OTHERS.put("clock", trKey("Saat farkı varsa bazal ve öğün saatleri doktorla konuşuldu"));
    }

    static final Set<String> CODES;

    static {
        var codes = new HashSet<>(OTHERS.keySet());
        codes.addAll(Care.ITEMS.keySet());
        CODES = Set.copyOf(codes);
    }

    /** Dönüş günü geçmemiş seyahatler, en yakın önce. */
    static List<Trip> view(List<CareRecord> records, List<Supply> supplies, LocalDate today) {
        return records.stream().filter(r -> r.kind().equals("trip") && !r.endsOn().isBefore(today))
                .sorted(comparing(CareRecord::startsOn).thenComparing(CareRecord::id)).map(r -> trip(r, records, supplies)).toList();
    }

    private static Trip trip(CareRecord r, List<CareRecord> records, List<Supply> supplies) {
        var days = (int) ChronoUnit.DAYS.between(r.startsOn(), r.endsOn()) + 1;
        var done = r.done() == null ? List.<String>of() : r.done();
        var items = new ArrayList<TripItem>();
        Care.ITEMS.forEach((item, name) -> Care.lastChange(records, item).ifPresent(change -> {
            var need = 2 * Math.ceilDiv(days, change.lastsDays());
            var boxes = supplies.stream().filter(s -> item.equals(s.item())).toList();
            // Seyahat bitmeden tarihi geçecek kutu sayılmaz.
            var inBag = boxes.isEmpty() ? null : (Integer) boxes.stream().filter(s -> "bag".equals(s.place()))
                    .filter(s -> s.expires() == null || !s.expires().isBefore(r.endsOn())).mapToInt(Supply::remaining).sum();
            items.add(new TripItem(item, trOf(name), need, inBag, done.contains(item)));
        }));
        OTHERS.forEach((code, text) -> items.add(new TripItem(code, trOf(text), null, null, done.contains(code))));
        return new Trip(r.id(), r.name(), r.startsOn(), r.endsOn(), days, items);
    }
}
