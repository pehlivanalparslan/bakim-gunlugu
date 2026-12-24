package org.bakimgunlugu;

import static java.util.Comparator.comparing;
import static java.util.stream.Collectors.counting;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.toList;
import static org.bakimgunlugu.Texts.tr;
import static org.bakimgunlugu.Texts.trKey;
import static org.bakimgunlugu.Texts.trOf;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.bakimgunlugu.CareModel.CareRecord;
import org.bakimgunlugu.Glucose.Reading;
import org.bakimgunlugu.Model.Event;

/**
 * Her öğünden sonra sensör şekerinin gidişi ve bolusun zamanı. Yalnız olanı gösterir; doz veya ayar önermez.
 * Güvenle hesaplanamayan rakam yazılmaz, nedeni notlarda söylenir.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
record MealOutcomes(int days, String from, String to, String now, Target target, Timing timing, List<Meal> meals, List<Similar> similar) {

    /** Bolusu erken ve geç yapılan öğünlerin karşılaştırması. İki grup da yeterli değilse early ve late yoktur. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Timing(String text, String note, Group early, Group late) {}

    /** lows: sonrasında 70'in altına inen öğün sayısı. */
    record Group(int meals, int medianRiseMgDl, int lows) {}

    /** minutesBefore: ilk bolustan öğüne kadar; eksiyse bolus öğünden sonradır. */
    record Bolus(double units, int minutesBefore) {}

    record Point(int minute, int mgDl) {}

    /**
     * state: measured, ongoing (süre dolmadı), mixed (90 dakika içinde başka öğün) veya insufficient (ölçüm eksik).
     * Tepe ilk 3 saatte, düşük ilk 4 saatte aranır; sonraki öğünden sonrası katılmaz.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Meal(String id, String at, String name, Double carbsG, String state, Integer startMgDl, Bolus bolus, Integer peakMgDl, Integer peakMinute,
            Integer riseMgDl, Integer lowestMgDl, Integer lowestMinute, List<String> notes, List<Point> points, Same same) {
        Meal with(Same same) {
            return new Meal(id, at, name, carbsG, state, startMgDl, bolus, peakMgDl, peakMinute, riseMgDl, lowestMgDl, lowestMinute, notes, points, same);
        }
    }

    /** Dönemde aynı adla kaydedilen, sonucu ölçülmüş öğünler (bu öğün dahil). */
    record Same(int meals, int medianRiseMgDl) {}

    /**
     * Aynı adı taşıyan en az iki öğün. measured: yükselişi hesaplanan öğün sayısı; egzersiz veya hastalıkla çakışanlar da sayılır,
     * sayısı withEvents içindedir. Yükselişler en az iki öğün ölçüldüyse yazılır.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Similar(String name, int meals, int measured, Integer lowestRiseMgDl, Integer medianRiseMgDl, Integer highestRiseMgDl, int lows, int withEvents, List<String> mealIds) {}

    private static final int PEAK_WINDOW = 180, LOW_WINDOW = 240, SHORTEST = 90, BEFORE = 30;
    private static final int LONGEST_GAP = 30;
    private static final int EXERCISE_BEFORE = 120, ILLNESS = 720;
    private static final int BOLUS_WINDOW = 60;
    private static final int LOW = 70;
    static final int EARLY_MINUTES = 10, ENOUGH_MEALS = 5;
    private static final Locale TURKISH = Locale.of("tr");
    private static final String INCOMPLETE = trKey("Miktarı bilinmeyen, teyit bekleyen veya olası kopya bolus var; miktar ve zaman eksik olabilir.");
    private static final String NOTE = trKey("Öğünler farklı olabilir; bu bir karşılaştırmadır, nedeni kanıtlamaz. ISPAD 2022 rehberi bolusun yemekten 15–20 dakika önce yapılmasını önerir. Şeker düşükse veya düşüyorsa beklemeyin; önce düşüğü düzeltin.");

    static MealOutcomes of(int days, Instant now, Target target, List<Reading> readings, List<Event> events, List<CareRecord> care) {
        var today = now.atOffset(CareRules.TURKEY).toLocalDate();
        var first = today.minusDays(days - 1L);
        var start = first.atStartOfDay().toInstant(CareRules.TURKEY);
        // Dönemin ilk öğününe, bir önceki günün son öğününün bolusu yazılmasın diye önceki gün de okunur.
        var meals = events.stream().filter(e -> "meal".equals(e.type())).filter(e -> !at(e).isBefore(start.minus(Duration.ofDays(1))) && !at(e).isAfter(now))
                .sorted(comparing(MealOutcomes::at).thenComparing(Event::id)).toList();
        var boluses = boluses(meals, events, now);
        var sorted = readings.stream().filter(r -> !r.at().isAfter(now)).sorted(comparing(Reading::at)).toList();
        var result = new ArrayList<Meal>();
        for (var i = 0; i < meals.size(); i++) {
            if (at(meals.get(i)).isBefore(start)) continue;
            var next = i + 1 < meals.size() ? minutes(at(meals.get(i)), at(meals.get(i + 1))) : Integer.MAX_VALUE;
            result.add(meal(meals.get(i), next, boluses.getOrDefault(meals.get(i).id(), List.of()), sorted, now, target, around(at(meals.get(i)), care)));
        }
        var rises = result.stream().filter(m -> m.riseMgDl() != null && m.name() != null)
                .collect(groupingBy(m -> key(m.name()), mapping(Meal::riseMgDl, toList())));
        var complete = result.reversed().stream().map(m -> {
            var same = m.name() == null ? null : rises.get(key(m.name()));
            return same == null || same.size() < 2 ? m : m.with(new Same(same.size(), median(same)));
        }).toList();
        return new MealOutcomes(days, first.toString(), today.toString(), CareRules.iso(now), target, timing(result, target), complete, similar(complete, care));
    }

    /** Öğünle aynı saatlerdeki egzersiz ve hastalık. Neden olarak değil, birlikte olduğu için yazılır. */
    private static List<String> around(Instant at, List<CareRecord> care) {
        var notes = new ArrayList<String>();
        for (var r : care) {
            var minutes = minutes(at, CareRules.instant(r.at()));
            if (r.kind().equals("exercise") && minutes + r.minutes() >= -EXERCISE_BEFORE && minutes <= LOW_WINDOW) {
                notes.add(tr("Aynı dönemde egzersiz kaydı var: {0}, {1} dakika.", r.name(), r.minutes()));
            }
            if (r.kind().equals("ketone") && Math.abs(minutes) <= ILLNESS && (CareAdvice.raised(r.ketoneMmolL()) || Boolean.TRUE.equals(r.vomiting()))) {
                notes.add(tr("Aynı dönemde yüksek keton veya kusma kaydı var; hastalık şekeri değiştirmiş olabilir."));
            }
        }
        return notes.stream().distinct().toList();
    }

    private static List<Similar> similar(List<Meal> meals, List<CareRecord> care) {
        var groups = meals.stream().filter(m -> m.name() != null).collect(groupingBy(m -> key(m.name()), LinkedHashMap::new, toList()));
        return groups.values().stream().filter(g -> g.size() > 1).map(g -> {
            var rises = g.stream().map(Meal::riseMgDl).filter(Objects::nonNull).toList();
            var enough = rises.size() > 1;
            return new Similar(g.getFirst().name(), g.size(), rises.size(), enough ? Collections.min(rises) : null, enough ? median(rises) : null,
                    enough ? Collections.max(rises) : null, (int) g.stream().filter(m -> m.lowestMgDl() != null).count(),
                    (int) g.stream().filter(m -> !around(CareRules.instant(m.at()), care).isEmpty()).count(), g.stream().map(Meal::id).toList());
        }).sorted(comparing(Similar::meals).reversed()).toList();
    }

    /** Her bolus en yakın öğüne yazılır; bir saatten uzaktaki bolus öğünün sayılmaz. */
    private static Map<String, List<Event>> boluses(List<Event> meals, List<Event> events, Instant now) {
        var result = new HashMap<String, List<Event>>();
        for (var e : events) {
            if (!"insulin".equals(e.type()) || !"bolus".equals(e.delivery()) || "recommended".equals(e.status()) || at(e).isAfter(now)) continue;
            if ("cancelled".equals(e.status()) && (e.deliveredUnits() == null || e.deliveredUnits() == 0)) continue;
            meals.stream().filter(m -> Math.abs(minutes(at(m), at(e))) <= BOLUS_WINDOW)
                    .min(comparing((Event m) -> Duration.between(at(m), at(e)).abs()))
                    .ifPresent(m -> result.computeIfAbsent(m.id(), k -> new ArrayList<>()).add(e));
        }
        return result;
    }

    private static Meal meal(Event e, int next, List<Event> boluses, List<Reading> all, Instant now, Target target, List<String> around) {
        var at = at(e);
        var end = Math.min(LOW_WINDOW, next);
        var near = near(all, at, end);
        var points = near.stream().map(r -> new Point(minutes(at, r.at()), r.mgDl())).toList();
        var notes = new ArrayList<>(around);

        var known = boluses.stream().filter(b -> units(b, now) != null).sorted(comparing(MealOutcomes::at)).toList();
        var bolus = known.isEmpty() ? null
                : new Bolus(Math.round(known.stream().mapToDouble(b -> units(b, now)).sum() * 1000) / 1000.0, minutes(at(known.getFirst()), at));
        if (known.size() < boluses.size()) notes.add(trOf(INCOMPLETE));
        else if (boluses.isEmpty()) notes.add(tr("Yakınında bolus kaydı yok."));

        var before = points.stream().filter(p -> p.minute() <= 0 && p.minute() >= -15).reduce((a, b) -> b);
        var start = before.or(() -> points.stream().filter(p -> p.minute() > 0 && p.minute() <= 10).findFirst()).orElse(null);
        if (start != null && start.mgDl() > target.highMgDl()) notes.add(tr("Öğüne şeker yüksekken başlandı; yükseliş olduğundan az görünebilir."));
        if (start != null && start.mgDl() < LOW) notes.add(tr("Öğüne şeker düşükken başlandı; yükselişin bir kısmı düşüğün düzelmesidir."));

        var peakEnd = Math.min(PEAK_WINDOW, next);
        var state = next < SHORTEST ? "mixed" : at.plus(Duration.ofMinutes(peakEnd)).isAfter(now) ? "ongoing"
                : start == null || hasGap(points, start.minute(), peakEnd) ? "insufficient" : "measured";
        switch (state) {
            case "mixed" -> notes.add(tr("{0} dakika sonra başka öğün var; iki öğünün etkisi ayrılamaz.", next));
            case "ongoing" -> notes.add(tr("3 saat dolmadı; tepe henüz belli değil."));
            case "insufficient" -> notes.add(tr("Ölçümlerde boşluk var; tepe hesaplanmadı."));
            default -> {
                if (next < PEAK_WINDOW) notes.add(tr("{0} dakika sonra başka öğün var; sonrası katılmadı.", next));
            }
        }
        Point peak = null;
        if (state.equals("measured")) {
            for (var p : points) if (p.minute() >= 0 && p.minute() <= peakEnd && (peak == null || p.mgDl() > peak.mgDl())) peak = p;
        }
        // Görülen düşük, dönemin kalanı eksik olsa da bildirilir. Karışık öğünde hangisine ait olduğu bilinmez.
        Point lowest = null;
        if (!state.equals("mixed")) {
            for (var p : points) if (p.minute() > 0 && p.mgDl() < LOW && (lowest == null || p.mgDl() < lowest.mgDl())) lowest = p;
        }
        return new Meal(e.id(), e.effectiveAt(), e.name(), e.consumedCarbsG(), state, start == null ? null : start.mgDl(), bolus,
                peak == null ? null : peak.mgDl(), peak == null ? null : peak.minute(), peak == null ? null : Math.max(0, peak.mgDl() - start.mgDl()),
                lowest == null ? null : lowest.mgDl(), lowest == null ? null : lowest.minute(), notes, points, null);
    }

    /** İki sensör birlikte kayıt yapıyorsa eğri ikisinin arasında zıplamasın: o öğünde en çok ölçümü olan kullanılır. */
    static List<Reading> near(List<Reading> sorted, Instant at, int end) {
        Instant from = at.minus(Duration.ofMinutes(BEFORE)), to = at.plus(Duration.ofMinutes(end));
        var near = sorted.subList(firstFrom(sorted, from), firstFrom(sorted, to.plusSeconds(1)));
        var counts = near.stream().collect(groupingBy(Reading::source, counting()));
        var source = counts.entrySet().stream().max(Map.Entry.<String, Long>comparingByValue().thenComparing(Map.Entry.comparingByKey())).map(Map.Entry::getKey);
        return near.stream().filter(r -> r.source().equals(source.orElseThrow())).toList();
    }

    private static int firstFrom(List<Reading> sorted, Instant time) {
        int low = 0, high = sorted.size();
        while (low < high) {
            var middle = (low + high) >>> 1;
            if (sorted.get(middle).at().isBefore(time)) low = middle + 1;
            else high = middle;
        }
        return low;
    }

    private static boolean hasGap(List<Point> points, int from, int to) {
        var last = from;
        for (var p : points) {
            if (p.minute() <= from) continue;
            if (p.minute() > to) break;
            if (p.minute() - last > LONGEST_GAP) return true;
            last = p.minute();
        }
        return to - last > LONGEST_GAP;
    }

    /** Yalnız aralıkta başlayan, sonucu ölçülmüş ve bolusu eksiksiz bilinen öğünler karşılaştırılır. */
    private static Timing timing(List<Meal> meals, Target target) {
        var usable = meals.stream().filter(m -> m.riseMgDl() != null && m.bolus() != null && !m.notes().contains(trOf(INCOMPLETE)))
                .filter(m -> m.startMgDl() >= target.lowMgDl() && m.startMgDl() <= target.highMgDl()).toList();
        var early = usable.stream().filter(m -> m.bolus().minutesBefore() >= EARLY_MINUTES).toList();
        var late = usable.stream().filter(m -> m.bolus().minutesBefore() < EARLY_MINUTES).toList();
        if (early.size() < ENOUGH_MEALS || late.size() < ENOUGH_MEALS) {
            return new Timing(tr("Bolus zamanını karşılaştırmak için en az {0} dakika önce ve daha geç bolus yapılan en az {1}'er öğün gerekir. Şu an {2} ve {3} uygun öğün var.", EARLY_MINUTES, ENOUGH_MEALS, early.size(), late.size()), trOf(NOTE), null, null);
        }
        Group e = group(early), l = group(late);
        return new Timing(tr("Bolusu yemekten en az {0} dakika önce yapılan {1} öğünde şeker ortanca {2} mg/dL yükseldi, daha geç yapılan {3} öğünde {4} mg/dL. Sonrasında 70'in altına inen öğün: {5} ve {6}.", EARLY_MINUTES, e.meals(), e.medianRiseMgDl(), l.meals(), l.medianRiseMgDl(), e.lows(), l.lows()), trOf(NOTE), e, l);
    }

    private static Group group(List<Meal> meals) {
        return new Group(meals.size(), median(meals.stream().map(Meal::riseMgDl).toList()), (int) meals.stream().map(Meal::lowestMgDl).filter(Objects::nonNull).count());
    }

    private static int median(List<Integer> values) {
        var sorted = values.stream().sorted().toList();
        var middle = sorted.size() / 2;
        return sorted.size() % 2 == 1 ? sorted.get(middle) : Math.round((sorted.get(middle - 1) + sorted.get(middle)) / 2f);
    }

    static String key(String name) {
        return name.strip().replaceAll("\\s+", " ").toLowerCase(TURKISH);
    }

    private static Double units(Event e, Instant now) {
        return CareRules.countedUnits(e, CareRules.day(e.effectiveAt()), now);
    }

    private static Instant at(Event e) {
        return CareRules.instant(e.effectiveAt());
    }

    private static int minutes(Instant from, Instant to) {
        return Math.round(Duration.between(from, to).toSeconds() / 60f);
    }
}
