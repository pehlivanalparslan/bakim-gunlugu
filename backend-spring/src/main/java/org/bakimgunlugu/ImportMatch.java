package org.bakimgunlugu;

import static java.util.Comparator.comparing;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import org.bakimgunlugu.ImportFile.Item;
import org.bakimgunlugu.ImportedRecords.Stored;
import org.bakimgunlugu.Model.Event;

/**
 * Dosyadaki öğün, parmak ucu ve dozlardan hangileri günlükte zaten var. Aynı olay başka bir yoldan, birkaç dakika farkla yazılmış olabilir.
 * Günlükteki bir kayıt dosyadan en çok bir kaydı karşılar: arka arkaya verilen iki eşit dozdan biri günlükteyse öteki yine eklenir.
 */
final class ImportMatch {
    private ImportMatch() {}

    private static final Duration NEAR = Duration.ofMinutes(15);

    /** known: zaten günlükte olan; fresh: eklenecek. */
    record Result(List<Stored> known, List<Stored> fresh) {}

    private record Pair(int item, Event event, Duration distance) {}

    static Result of(ImportFile file, List<Event> diary, Instant now) {
        var records = stored(file, now);
        var imported = diary.stream().filter(e -> e.source().name().equals(file.source)).map(Event::id).collect(Collectors.toSet());
        var others = new TreeMap<Instant, List<Event>>();
        for (var e : diary) {
            if (!e.source().name().equals(file.source) && counts(e)) others.computeIfAbsent(CareRules.instant(e.effectiveAt()), t -> new ArrayList<>()).add(e);
        }
        var pairs = new ArrayList<Pair>();
        for (var i = 0; i < records.size(); i++) {
            var record = records.get(i);
            if (imported.contains(record.id())) continue;
            var at = CareRules.instant(record.at());
            for (var near : others.subMap(at.minus(NEAR), true, at.plus(NEAR), true).entrySet()) {
                for (var e : near.getValue()) if (same(record, e)) pairs.add(new Pair(i, e, Duration.between(at, near.getKey()).abs()));
            }
        }
        pairs.sort(comparing(Pair::distance).thenComparing(Pair::item).thenComparing(p -> p.event().id()));
        var matched = new HashSet<Integer>();
        var used = new HashSet<String>();
        for (var p : pairs) {
            if (matched.contains(p.item()) || used.contains(p.event().id())) continue;
            matched.add(p.item());
            used.add(p.event().id());
        }
        var known = new ArrayList<Stored>();
        var fresh = new ArrayList<Stored>();
        for (var i = 0; i < records.size(); i++) (matched.contains(i) || imported.contains(records.get(i).id()) ? known : fresh).add(records.get(i));
        return new Result(known, fresh);
    }

    /** Kimlik içerikten üretilir: aynı dosya veya çakışan dönemin dosyası yeniden seçilince ikinci kayıt oluşmaz. */
    private static List<Stored> stored(ImportFile file, Instant now) {
        var seen = new HashMap<String, Integer>();
        var result = new ArrayList<Stored>();
        for (Item i : file.items) {
            var content = String.join("|", file.source, i.type(), i.at().toString(), String.valueOf(i.delivery()), plain(i.units()), plain(i.carbsG()), String.valueOf(i.mgDl()));
            var id = UUID.nameUUIDFromBytes((content + "|" + seen.merge(content, 1, Integer::sum)).getBytes(StandardCharsets.UTF_8)).toString();
            result.add(new Stored(id, i.type(), CareRules.iso(i.at()), CareRules.iso(now), i.mgDl(), i.carbsG(), i.delivery(), i.requested(), i.units(), i.kind()));
        }
        return result;
    }

    private static String plain(BigDecimal value) {
        return value == null ? "" : value.stripTrailingZeros().toPlainString();
    }

    /** Uygulanmamış öneri, iptal ve zaten başka kaydın kopyası sayılan doz, dosyadaki dozun karşılığı değildir. */
    private static boolean counts(Event e) {
        return !"insulin".equals(e.type()) || List.of("started", "completed", "partial").contains(e.status()) && e.possibleDuplicateOf() == null;
    }

    private static boolean same(Stored record, Event e) {
        if (!record.type().equals(e.type())) return false;
        return switch (record.type()) {
            // mmol/L'den çevrilen değer 1 mg/dL oynayabilir.
            case "fingerstick" -> Math.abs(record.mgDl() - e.value()) <= 1;
            // Aynı öğünün karbonhidratı iki yerde farklı yazılmış olabilir.
            case "meal" -> true;
            default -> record.delivery().equals(e.delivery())
                    && (record.units() == null || e.deliveredUnits() == null || Math.abs(record.units().doubleValue() - e.deliveredUnits()) < 0.005);
        };
    }
}
