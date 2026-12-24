package org.bakimgunlugu;

import static java.util.Comparator.comparing;
import static java.util.stream.Collectors.toSet;
import static org.bakimgunlugu.Texts.tr;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import org.bakimgunlugu.CareModel.CareRecord;
import org.bakimgunlugu.Glucose.Reading;
import org.bakimgunlugu.Report.Span;

/**
 * Şekerin takvim günü yerine kişinin kendi uykusuna göre dağılımı; vardiyalı çalışan için gece saat 00.00'da başlamaz. Her ölçüm tek
 * gruba yazılır, bu yüzden gece yarısını aşan uykuda kayıp veya tekrar olmaz.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
record SleepReport(int days, String from, String to, String now, Target target, SleepHours usual, List<Group> groups, List<Sleep> sleeps, List<String> notes) {

    /** code: asleep, wake (uyandıktan sonraki 3 saat) veya awake (günün kalanı). Ölçüm yoksa yüzdeler yoktur. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Group(String code, String title, long measuredMinutes, Integer averageMgDl, Double belowPercent, Double inRangePercent, Double abovePercent) {}

    /** recordId: elle yazılan uyku; alışılmış saatlerden gelende yoktur. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Sleep(String recordId, String start, String end, long measuredMinutes, Integer lowestMgDl, long lowMinutes) {}

    private record Period(String recordId, Instant start, Instant end) {
        boolean contains(Instant time) {
            return !time.isBefore(start) && time.isBefore(end);
        }

        boolean overlaps(Period other) {
            return start.isBefore(other.end) && other.start.isBefore(end);
        }
    }

    private static final Duration AFTER_WAKE = Duration.ofHours(3);
    /** Kestirmenin ardından "uyanınca" dönemi başlamaz. */
    private static final Duration MAIN_SLEEP = Duration.ofHours(3);
    private static final int LOW = 70;
    private static final int SHOWN = 14;

    static SleepReport of(int days, Instant now, Target target, SleepHours usual, List<CareRecord> records, List<Reading> readings) {
        var today = now.atOffset(CareRules.TURKEY).toLocalDate();
        var first = today.minusDays(days - 1L);
        var start = first.atStartOfDay().toInstant(CareRules.TURKEY);
        var sleeps = sleeps(records, usual, first, today, now).stream().filter(s -> s.end().isAfter(start)).toList();
        var spans = Report.spans(readings, now).stream().filter(s -> !s.at().isBefore(start)).toList();
        // Öğlenden öğlene bir günün uykusu bilinmiyorsa o gün uyanık sayılmaz, hiçbir gruba katılmaz. Alışılmış saat varsa her gün bilinir;
        // bugünün uykusu daha başlamamış olsa da öğleden sonraki ölçümler kaybolmaz.
        var recordedDays = sleeps.stream().map(p -> noonDay(p.start())).collect(toSet());
        Predicate<LocalDate> known = d -> usual != null || recordedDays.contains(d);
        var unknown = spans.stream().map(s -> noonDay(s.at())).filter(known.negate()).distinct().count();
        List<Span> asleep = new ArrayList<>(), wake = new ArrayList<>(), awake = new ArrayList<>();
        for (var s : spans) {
            if (sleeps.stream().anyMatch(p -> p.contains(s.at()))) asleep.add(s);
            else if (sleeps.stream().anyMatch(p -> !Duration.between(p.start(), p.end()).minus(MAIN_SLEEP).isNegative()
                    && !s.at().isBefore(p.end()) && s.at().isBefore(p.end().plus(AFTER_WAKE)))) wake.add(s);
            else if (known.test(noonDay(s.at()))) awake.add(s);
        }
        var notes = new ArrayList<String>();
        if (sleeps.isEmpty()) notes.add(tr("Uyku saati yok. Alışılmış uyku ve uyanma saatinizi yazın ya da uykularınızı tek tek kaydedin."));
        else if (usual != null && sleeps.stream().anyMatch(s -> s.recordId() != null)) {
            notes.add(tr("Uyku kaydı olan günlerde yalnız kaydınız, öbür günlerde alışılmış saatleriniz kullanıldı."));
        }
        if (!sleeps.isEmpty() && unknown > 0) notes.add(tr("Uykusu bilinmeyen {0} gün katılmadı. Alışılmış uyku saatinizi yazarsanız onlar da katılır.", unknown));
        var groups = sleeps.isEmpty() ? List.<Group>of()
                : List.of(group("asleep", tr("Uykuda"), asleep, target), group("wake", tr("Uyandıktan sonraki 3 saat"), wake, target), group("awake", tr("Günün kalanı"), awake, target));
        return new SleepReport(days, first.toString(), today.toString(), CareRules.iso(now), target, usual, groups,
                sleeps.reversed().stream().limit(SHOWN).map(p -> sleep(p, spans)).toList(), notes);
    }

    /** Öğlenden öğlene bir günde uyku kaydı varsa o günün alışılmış saati kullanılmaz. Süren uyku şu ana kadar sayılır. */
    private static List<Period> sleeps(List<CareRecord> records, SleepHours usual, LocalDate first, LocalDate today, Instant now) {
        var recorded = records.stream().filter(r -> r.kind().equals("sleep"))
                .map(r -> new Period(r.id(), CareRules.instant(r.at()), CareRules.instant(r.at()).plus(Duration.ofMinutes(r.minutes())))).toList();
        var result = new ArrayList<>(recorded);
        if (usual != null) {
            LocalTime sleepAt = LocalTime.parse(usual.sleepAt()), wakeAt = LocalTime.parse(usual.wakeAt());
            for (var day = first.minusDays(1); !day.isAfter(today); day = day.plusDays(1)) {
                var noon = day.atTime(12, 0).toInstant(CareRules.TURKEY);
                var around = new Period(null, noon, noon.plus(Duration.ofDays(1)));
                var start = (sleepAt.getHour() < 12 ? day.plusDays(1) : day).atTime(sleepAt).toInstant(CareRules.TURKEY);
                var length = Duration.between(sleepAt, wakeAt);
                var end = start.plus(length.isNegative() ? length.plusDays(1) : length);
                var period = new Period(null, start, end.isAfter(now) ? now : end);
                if (start.isBefore(now) && recorded.stream().noneMatch(r -> around.contains(r.start()) || r.overlaps(period))) result.add(period);
            }
        }
        result.sort(comparing(Period::start).thenComparing(Period::end));
        return result;
    }

    private static LocalDate noonDay(Instant time) {
        return time.minus(Duration.ofHours(12)).atOffset(CareRules.TURKEY).toLocalDate();
    }

    private static Group group(String code, String title, List<Span> spans, Target target) {
        var measured = Report.minutes(spans);
        return new Group(code, title, Math.round(measured),
                spans.isEmpty() ? null : (int) Math.round(spans.stream().mapToDouble(s -> s.mgDl() * s.minutes()).sum() / measured),
                Report.percent(spans, v -> v < target.lowMgDl()), Report.percent(spans, v -> v >= target.lowMgDl() && v <= target.highMgDl()),
                Report.percent(spans, v -> v > target.highMgDl()));
    }

    private static Sleep sleep(Period p, List<Span> spans) {
        var during = spans.stream().filter(s -> p.contains(s.at())).toList();
        var lowest = during.stream().mapToInt(Span::mgDl).min();
        return new Sleep(p.recordId(), CareRules.iso(p.start()), CareRules.iso(p.end()), Math.round(Report.minutes(during)),
                lowest.isPresent() ? lowest.getAsInt() : null, Math.round(Report.minutes(during.stream().filter(s -> s.mgDl() < LOW).toList())));
    }
}
