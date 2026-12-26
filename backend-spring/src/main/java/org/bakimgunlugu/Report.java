package org.bakimgunlugu;

import static java.util.Comparator.comparing;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toList;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.function.IntPredicate;
import org.bakimgunlugu.Glucose.Reading;
import org.bakimgunlugu.Model.Event;

/**
 * Bugün dahil son {@code days} takvim gününün sensör raporu. Yüzdeler ölçülen süreye göredir; ölçülmeyen süre hiçbir
 * aralığa yazılmaz, coveragePercent ile ayrıca bildirilir.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
record Report(int days, String from, String to, String now, Target target, long measuredMinutes, double coveragePercent, int daysWithData,
        List<Band> bands, Double averageMgDl, Double deviationMgDl, Double variationPercent, Double estimatedA1cPercent, Integer lowEpisodes, Integer highEpisodes, Previous previous,
        List<Hour> hours, List<Day> daily, List<SourceCount> sources, int adviceDays, List<Advice.Item> advice) {

    /** Sınırlar dahildir; açık uçta alan yoktur. percent, ölçülen sürenin payıdır. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Band(String code, Integer fromMgDl, Integer toMgDl, long minutes, double percent) {}

    record Previous(double inRangePercent, double coveragePercent) {}

    /** Günün o saatindeki ölçümlerin dağılımı: ölçülen sürenin yüzde 10, 25, 50, 75 ve 90'ının altında kaldığı değerler. */
    record Hour(int hour, int p10, int p25, int median, int p75, int p90, int days) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Day(String day, long measuredMinutes, Double belowPercent, Double inRangePercent, Double abovePercent) {}

    record SourceCount(String name, int readings) {}

    /** Bir ölçümün temsil ettiği süre. */
    record Span(Instant at, int mgDl, double minutes) {
        LocalDate day() {
            return at.atOffset(CareRules.TURKEY).toLocalDate();
        }

        int hour() {
            return at.atOffset(CareRules.TURKEY).getHour();
        }
    }

    /** Libre geçmişi 15 dakikada bir verir. Daha uzun aralık ölçülmemiş sayılır. */
    private static final double LONGEST_STEP = 16;
    /** Yanında başka ölçüm olmayan ölçüm, iki yanındaki 2,5 dakikayı temsil eder. */
    private static final double ALONE = 2.5;
    /** Özetlerin güvenilir sayılması için gereken veri (ADA Standards of Care 2026, Tablo 6.2). */
    static final double ENOUGH_COVERAGE = 70;
    private static final int ENOUGH_DAYS = 14;

    /** En az bu kadar süren düşük veya yüksek bir dönem sayılır; aralıkta bu kadar kalınca biter (Danne ve ark. 2017, uluslararası CGM uzlaşısı). */
    private static final double EPISODE = 15;
    /** Bundan uzun boşlukta aynı dönemin sürdüğü varsayılmaz. */
    private static final double EPISODE_GAP = 30;

    static Report of(int days, Instant now, Target target, List<Reading> readings, List<Event> events) {
        var today = now.atOffset(CareRules.TURKEY).toLocalDate();
        var first = today.minusDays(days - 1L);
        var start = startOf(first);
        var all = spans(readings, now);
        var spans = all.stream().filter(s -> !s.at().isBefore(start)).toList();
        var measured = minutes(spans);
        var coverage = coverage(measured, start, now);
        IntPredicate inRange = v -> v >= target.lowMgDl() && v <= target.highMgDl();

        // Önceki dönem aynı uzunluktadır: ondan önceki günlerin aynı saatinde biter.
        var beforeStart = start.minus(Duration.ofDays(days));
        var beforeEnd = now.minus(Duration.ofDays(days));
        var before = all.stream().filter(s -> !s.at().isBefore(beforeStart) && s.at().isBefore(beforeEnd)).toList();
        var beforeCoverage = coverage(minutes(before), beforeStart, beforeEnd);
        var comparable = coverage >= ENOUGH_COVERAGE && beforeCoverage >= ENOUGH_COVERAGE;

        var byDay = spans.stream().collect(groupingBy(Span::day));
        var daily = new ArrayList<Day>();
        for (var date = first; !date.isAfter(today); date = date.plusDays(1)) {
            var ofDay = byDay.getOrDefault(date, List.of());
            daily.add(new Day(date.toString(), Math.round(minutes(ofDay)), percent(ofDay, v -> v < target.lowMgDl()), percent(ofDay, inRange),
                    percent(ofDay, v -> v > target.highMgDl())));
        }
        var hours = new ArrayList<Hour>();
        spans.stream().sorted(comparing(Span::mgDl)).collect(groupingBy(Span::hour, TreeMap::new, toList())).forEach((hour, ofHour) ->
            hours.add(new Hour(hour, below(ofHour, .1), below(ofHour, .25), below(ofHour, .5), below(ofHour, .75), below(ofHour, .9),
                    (int) ofHour.stream().map(Span::day).distinct().count())));
        var counts = new TreeMap<String, Integer>();
        readings.stream().filter(r -> !r.at().isBefore(start) && !r.at().isAfter(now)).forEach(r -> counts.merge(r.source(), 1, Integer::sum));

        Double average = null, deviation = null, variation = null, a1c = null;
        if (!spans.isEmpty()) {
            var mean = spans.stream().mapToDouble(s -> s.mgDl() * s.minutes()).sum() / measured;
            var variance = spans.stream().mapToDouble(s -> (s.mgDl() - mean) * (s.mgDl() - mean) * s.minutes()).sum() / measured;
            average = round(mean);
            deviation = round(Math.sqrt(variance));
            variation = round(100 * Math.sqrt(variance) / mean);
            // GMI: Bergenstal ve ark. 2018. Az veriyle yanıltıcı olur.
            if (days >= ENOUGH_DAYS && coverage >= ENOUGH_COVERAGE) a1c = round(3.31 + 0.02392 * mean);
        }
        var bands = bands(spans, target);
        var adviceDays = Math.min(days, ENOUGH_DAYS);
        var adviceStart = startOf(today.minusDays(adviceDays - 1L));
        var recent = spans.stream().filter(s -> !s.at().isBefore(adviceStart)).toList();
        var recentEvents = events.stream().filter(e -> !CareRules.instant(e.effectiveAt()).isBefore(adviceStart)).toList();
        return new Report(days, first.toString(), today.toString(), CareRules.iso(now), target, Math.round(measured), round(coverage),
                (int) daily.stream().filter(d -> d.measuredMinutes() > 0).count(), bands, average, deviation, variation, a1c,
                spans.isEmpty() ? null : episodes(spans, v -> v < target.lowMgDl()), spans.isEmpty() ? null : episodes(spans, v -> v > target.highMgDl()),
                comparable ? new Previous(percent(before, inRange), round(beforeCoverage)) : null, hours, daily,
                counts.entrySet().stream().map(c -> new SourceCount(c.getKey(), c.getValue())).toList(),
                adviceDays, Advice.of(recent, recentEvents, target, coverage(minutes(recent), adviceStart, now)));
    }

    /** Ardışık iki ölçümün arası yarı yarıya paylaşılır; sık ölçülen veya iki kaynaktan gelen saatler ağır basmaz. */
    static List<Span> spans(List<Reading> readings, Instant now) {
        var sorted = readings.stream().filter(r -> !r.at().isAfter(now)).sorted(comparing(Reading::at)).toList();
        var result = new ArrayList<Span>();
        for (var i = 0; i < sorted.size(); i++) {
            var at = sorted.get(i).at();
            var before = i == 0 ? ALONE : side(at, sorted.get(i - 1).at());
            var after = i == sorted.size() - 1 ? Math.min(ALONE, between(at, now)) : side(sorted.get(i + 1).at(), at);
            result.add(new Span(at, sorted.get(i).mgDl(), before + after));
        }
        return result;
    }

    private static double side(Instant later, Instant earlier) {
        var step = between(earlier, later);
        return step <= LONGEST_STEP ? step / 2 : ALONE;
    }

    private static double between(Instant from, Instant to) {
        return Duration.between(from, to).toSeconds() / 60.0;
    }

    private static Instant startOf(LocalDate day) {
        return day.atStartOfDay().toInstant(CareRules.TURKEY);
    }

    static double minutes(List<Span> spans) {
        return spans.stream().mapToDouble(Span::minutes).sum();
    }

    /** Art arda düşük veya yüksek ölçümler tek dönemdir; kısa süre aralığa girip çıkmak onu ikiye bölmez. */
    static int episodes(List<Span> spans, IntPredicate inside) {
        var count = 0;
        double in = 0, out = 0;
        Instant last = null;
        for (var s : spans) {
            if (last != null && between(last, s.at()) > EPISODE_GAP) in = out = 0;
            last = s.at();
            if (inside.test(s.mgDl())) {
                if (in < EPISODE && in + s.minutes() >= EPISODE) count++;
                in += s.minutes();
                out = 0;
            } else if ((out += s.minutes()) >= EPISODE) in = 0;
        }
        return count;
    }

    /** Ölçüm yoksa null: yüzde sıfır değildir. */
    static Double percent(List<Span> spans, IntPredicate values) {
        if (spans.isEmpty()) return null;
        return round(100 * spans.stream().filter(s -> values.test(s.mgDl())).mapToDouble(Span::minutes).sum() / minutes(spans));
    }

    private static double coverage(double measured, Instant start, Instant end) {
        return Math.min(100, 100 * measured / Math.max(1, between(start, end)));
    }

    private static int below(List<Span> sortedByValue, double share) {
        var limit = share * minutes(sortedByValue);
        var sum = 0.0;
        for (var s : sortedByValue) {
            sum += s.minutes();
            if (sum >= limit) return s.mgDl();
        }
        return sortedByValue.getLast().mgDl();
    }

    private static List<Band> bands(List<Span> spans, Target target) {
        if (spans.isEmpty()) return List.of();
        return List.of(band(spans, "VERY_LOW", null, 53), band(spans, "LOW", 54, target.lowMgDl() - 1),
                band(spans, "IN_RANGE", target.lowMgDl(), target.highMgDl()), band(spans, "HIGH", target.highMgDl() + 1, 250),
                band(spans, "VERY_HIGH", 251, null));
    }

    private static Band band(List<Span> spans, String code, Integer from, Integer to) {
        IntPredicate inside = v -> (from == null || v >= from) && (to == null || v <= to);
        return new Band(code, from, to, Math.round(minutes(spans.stream().filter(s -> inside.test(s.mgDl())).toList())), percent(spans, inside));
    }

    static double round(double value) {
        return Math.round(value * 10) / 10.0;
    }
}
