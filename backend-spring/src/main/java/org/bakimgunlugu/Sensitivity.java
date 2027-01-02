package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;
import static org.bakimgunlugu.Texts.trKey;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import org.bakimgunlugu.CareModel.CareRecord;
import org.bakimgunlugu.DoseEstimate.Finder;
import org.bakimgunlugu.DoseEstimate.Measured;
import org.bakimgunlugu.DoseEstimate.Reason;
import org.bakimgunlugu.DoseEstimate.Sample;
import org.bakimgunlugu.DoseEstimate.Skipped;
import org.bakimgunlugu.Glucose.Reading;
import org.bakimgunlugu.Model.Event;

/**
 * 1 ünite insülinin şekeri ne kadar düşürdüğü: günün saatine, haftalara ve bakım kayıtlarına göre. Düzeltmelerin seçimi ve hesabı
 * DoseEstimate ile aynıdır. Hiçbir ayarı değiştirmez ve değer önermez. Klinik olarak doğrulanmamıştır; yöntem ve sınırlar README'dedir.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
record Sensitivity(int days, String from, String to, String now, String blocked, int records, List<Group> hours, List<Group> periods, List<Link> links,
        List<Skipped> skipped, List<String> notes) {

    /** lowMgDl ve highMgDl: kayıtların ortadaki yarısı; güvenle hesaplanamıyorsa yoktur, nedeni text içindedir. lows: sonrasında 70'in altına inilen düzeltmeler. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Group(String title, int records, int lows, Integer lowMgDl, Integer highMgDl, BigDecimal currentMgDl, String text) {}

    /** Birlikte görülen değişim; neden bildirmez. */
    record Link(String title, String text, List<Group> groups) {}

    private record Result(Group group, Measured measured) {}

    private static final int WEEKS = 12, RECENT_WEEKS = 4;
    static final int DAYS = WEEKS * 7;
    /** Egzersiz sonrası düşük şeker en çok 6-15 saat sonra görülür, daha uzun da sürebilir (Moser ve ark. 2020, PMC7702152). */
    private static final Duration AFTER_EXERCISE = Duration.ofHours(24);
    private static final Duration FRESH_SET = Duration.ofHours(48);
    /** Takılı süre yazılan sürenin bu katını geçtiyse arada yazılmamış değişim vardır. */
    private static final int MISSED = 2;
    /** İki ortancanın farkı, farkın standart hatasının bu katından küçükse rastlantıdan ayrılamaz. */
    private static final double CLEAR = 2;
    private static final List<String> NOTES = List.of(
            trKey("Yalnız yemekten ve egzersizden ayrı, etkisi süren insülini bilinen düzeltmeler ölçülür. Aralık, kayıtların ortadaki yarısını gösterir."),
            trKey("Birlikte görülen iki şeyden biri ötekinin nedeni olmayabilir. Günün saati, yazılmamış yemek veya egzersiz ve bazal da sonucu değiştirir."),
            trKey("Bu analiz hiçbir ayarı değiştirmez ve klinik olarak doğrulanmamıştır. İDF'nizi değiştirmeden önce diyabet ekibinizle konuşun."));

    static Sensitivity of(Instant now, List<Reading> readings, List<Event> events, DoseSettings settings, List<CareRecord> care, boolean showCare,
            List<Instant> unrecorded, List<PumpGaps.Gap> pumpGaps) {
        var today = now.atOffset(CareRules.TURKEY).toLocalDate();
        var first = today.minusDays(DAYS - 1L);
        if (settings != null && settings.automatic()) {
            return new Sensitivity(DAYS, first.toString(), today.toString(), CareRules.iso(now),
                    tr("İnsülini kendisi ayarlayan bir sistem kullanıyorsunuz. Onun verdiği ve kıstığı insülin burada tam bilinmediği için duyarlılık kayıtlardan güvenle hesaplanamaz."),
                    0, List.of(), List.of(), List.of(), List.of(), List.of());
        }
        var found = new Finder(now, first.atStartOfDay().toInstant(CareRules.TURKEY), readings, events, NowAdvice.action(settings), care, showCare, unrecorded, pumpGaps)
                .findCorrections();
        var usual = found.corrections;
        var lows = found.correctionLows.stream().filter(t -> !found.ill(t)).toList();

        var hours = DoseEstimate.slots(settings).stream()
                .map(s -> group(s.title(), usual, lows, s::has, settings == null ? null : settings.at(s.from()).mgDlPerUnit()).group()).toList();
        var weeks = periods(usual, lows, today, 7);
        // Haftalar tek başına yetmiyorsa daha uzun dönemler karşılaştırılır.
        var periods = weeks.stream().filter(g -> g.lowMgDl() != null).count() >= 2 ? weeks : periods(usual, lows, today, RECENT_WEEKS * 7);

        var links = new ArrayList<Link>();
        var recent = today.minusDays(RECENT_WEEKS * 7L - 1).atStartOfDay().toInstant(CareRules.TURKEY);
        links.add(link(tr("Son haftalar"), group(tr("Son {0} hafta", RECENT_WEEKS), usual, lows, t -> !t.isBefore(recent), null),
                group(tr("Önceki {0} hafta", WEEKS - RECENT_WEEKS), usual, lows, t -> t.isBefore(recent), null)));
        if (showCare) {
            Predicate<Instant> exercised = t -> exercised(care, t);
            links.add(link(tr("Egzersiz"), group(tr("Egzersizden sonraki 2–24 saat"), usual, lows, exercised, null),
                    group(tr("Önceki 24 saatte egzersiz kaydı yok"), usual, lows, exercised.negate(), null)));
            links.add(link(tr("Hastalık"), group(tr("Yüksek keton veya kusma kaydına yakın"), found.illCorrections, found.correctionLows, found::ill, null),
                    group(tr("Öteki günler"), usual, lows, t -> true, null)));
            links.add(link(tr("İnfüzyon seti"), group(tr("Set 2 günden uzun süredir takılı"), usual, lows, t -> worn(care, t) != null && worn(care, t).compareTo(FRESH_SET) >= 0, null),
                    group(tr("Setin ilk 2 günü"), usual, lows, t -> worn(care, t) != null && worn(care, t).compareTo(FRESH_SET) < 0, null)));
        }
        var skipped = found.skipped.entrySet().stream()
                .map(e -> new Skipped(Texts.trOf(e.getKey().text), e.getValue() - (e.getKey() == Reason.ILLNESS ? found.illCorrections.size() : 0)))
                .filter(s -> s.count() > 0).toList();
        return new Sensitivity(DAYS, first.toString(), today.toString(), CareRules.iso(now), null, usual.size(), hours, periods, links, skipped,
                NOTES.stream().map(Texts::trOf).toList());
    }

    private static Result group(String title, List<Sample> samples, List<Instant> lowTimes, Predicate<Instant> in, BigDecimal current) {
        var used = samples.stream().filter(s -> in.test(s.at())).toList();
        var lows = (int) lowTimes.stream().filter(in).count();
        if (DoseEstimate.lowsMatter(lows, used.size())) {
            return new Result(new Group(title, used.size(), lows, null, null, current,
                    tr("{0} düzeltmeden sonra şeker 70'in altına indi. Bunlar ölçülemediği için aralık verilmiyor; insülin burada daha güçlü etki ediyor olabilir.", lows)), null);
        }
        if (!DoseEstimate.enough(used)) {
            return new Result(new Group(title, used.size(), lows, null, null, current,
                    tr("{0} uygun düzeltme var; en az {1} farklı günden {2} gerekir.", used.size(), DoseEstimate.ENOUGH_DAYS, DoseEstimate.ENOUGH)), null);
        }
        var m = DoseEstimate.factor(used, lows);
        if (m == null) {
            return new Result(new Group(title, used.size(), lows, null, null, current,
                    tr("{0} düzeltme var, ama sonuçları birbirinden çok farklı; güvenilir bir aralık çıkmıyor.", used.size())), null);
        }
        int low = (int) Math.floor(m.low()), high = (int) Math.ceil(m.high());
        var text = tr("{0} düzeltmeden.", used.size()) + (lows == 0 ? "" : tr(" {0} düzeltmeden sonra şeker 70'in altına indi.", lows));
        if (current != null) {
            var own = NowAdvice.number(current.doubleValue());
            text += current.doubleValue() > high ? tr(" Girdiğiniz İDF ({0}) bu aralığın üstünde: kayıtlarda 1 ünite, ayarınızın varsaydığından az düşürmüş.", own)
                    : current.doubleValue() < low ? tr(" Girdiğiniz İDF ({0}) bu aralığın altında: kayıtlarda 1 ünite, ayarınızın varsaydığından çok düşürmüş.", own)
                    : tr(" Girdiğiniz İDF ({0}) bu aralıkta.", own);
        }
        return new Result(new Group(title, used.size(), lows, low, high, current, text), m);
    }

    /** Yeniden eskiye, her biri `length` gün. */
    private static List<Group> periods(List<Sample> samples, List<Instant> lows, LocalDate today, int length) {
        return IntStream.range(0, DAYS / length).mapToObj(i -> {
            var last = today.minusDays((long) i * length);
            var first = last.minusDays(length - 1L);
            return group(VisitSummary.day(first) + "–" + VisitSummary.day(last), samples, lows, t -> {
                var day = t.atOffset(CareRules.TURKEY).toLocalDate();
                return !day.isBefore(first) && !day.isAfter(last);
            }, null).group();
        }).toList();
    }

    private static Link link(String title, Result a, Result b) {
        return new Link(title, compare(a, b), List.of(a.group(), b.group()));
    }

    private static String compare(Result a, Result b) {
        if (a.measured() == null || b.measured() == null) return tr("İki grupta da güvenilir aralık çıkmadığı için karşılaştırılmadı.");
        var difference = a.measured().median() - b.measured().median();
        if (Math.abs(difference) <= CLEAR * Math.hypot(a.measured().error(), b.measured().error())) return tr("İki grup arasında belirgin fark görülmedi.");
        return difference > 0 ? tr("\"{0}\" grubunda 1 ünite şekeri daha çok düşürmüş; duyarlılık daha yüksek görünüyor. Nedeni bu olmayabilir.", a.group().title())
                : tr("\"{0}\" grubunda 1 ünite şekeri daha az düşürmüş; duyarlılık daha düşük görünüyor. Nedeni bu olmayabilir.", a.group().title());
    }

    /** İlk 2 saatte biten egzersiz düzeltmeyi zaten ölçüm dışı bırakır. */
    private static boolean exercised(List<CareRecord> care, Instant at) {
        return care.stream().filter(r -> r.kind().equals("exercise")).anyMatch(r -> {
            var end = CareRules.instant(r.at()).plus(Duration.ofMinutes(r.minutes()));
            return !end.isAfter(at) && !end.isBefore(at.minus(AFTER_EXERCISE));
        });
    }

    /** Setin o anda takılı olduğu süre; değişim yazılmamışsa veya atlanmış görünüyorsa null. */
    private static Duration worn(List<CareRecord> care, Instant at) {
        return care.stream().filter(r -> r.kind().equals("change") && "set".equals(r.item()) && !CareRules.instant(r.at()).isAfter(at))
                .max(java.util.Comparator.comparing(r -> CareRules.instant(r.at())))
                .map(r -> {
                    var worn = Duration.between(CareRules.instant(r.at()), at);
                    return worn.compareTo(Duration.ofDays((long) MISSED * r.lastsDays())) > 0 ? null : worn;
                }).orElse(null);
    }
}
