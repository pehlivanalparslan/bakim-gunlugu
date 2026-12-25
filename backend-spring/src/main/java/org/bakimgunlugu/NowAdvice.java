package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.bakimgunlugu.CareModel.Ketone;
import org.bakimgunlugu.Glucose.Reading;
import org.bakimgunlugu.Model.Event;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Şu anki duruma göre öneri. Doz rakamı yalnız kişinin kendi girdiği değerlerden, adımları gösterilerek hesaplanır.
 * Güvenle hesaplanamıyorsa rakam yerine nedeni yazılır. Hiçbir cihaza komut gönderilmez.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
record NowAdvice(String now, Current glucose, String level, String title, String action, Double activeUnits, List<ActiveDose> activeDoses,
        Dose dose, List<String> noDose, List<String> notes) {

    /** changePerMinute: son 15–20 dakikanın eğimi, mg/dL/dakika; hesaplanamıyorsa yoktur. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Current(int mgDl, String at, String source, Double changePerMinute) {}

    record ActiveDose(String at, double units, double remainingUnits) {}

    /** units = karşılanacak öğün + düzeltme − düşülen aktif insülin, adıma aşağı yuvarlanmış. */
    record Dose(double units, double mealUnits, double correctionUnits, double activeSubtracted, List<String> steps, String validUntil) {}

    /** ketones: none, present veya unknown. dosesComplete: kişi son saatlerdeki bütün dozların günlükte olduğunu söyledi. */
    record Question(BigDecimal carbsG, Boolean dosesComplete, String ketones) {
        void check() {
            var carbsValid = carbsG == null || carbsG.signum() >= 0 && carbsG.compareTo(new BigDecimal(300)) <= 0 && carbsG.stripTrailingZeros().scale() <= 1;
            if (!carbsValid) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, tr("Karbonhidrat 0 ile 300 g arasında, en çok bir ondalıklı olmalı"));
            if (ketones != null && !List.of("none", "present", "unknown").contains(ketones)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, tr("Keton yanıtı none, present veya unknown olmalı"));
            }
        }
    }

    /** Bundan eski ölçümle doz hesaplanmaz. */
    static final Duration FRESH = Duration.ofMinutes(10);
    /** Bundan eski normal ölçüm, şeker çok yüksekken yeterli sayılmaz. */
    private static final Duration KETONE_FRESH = Duration.ofHours(2);
    private static final Duration AFTER_LOW = Duration.ofMinutes(15);
    private static final Duration TREND = Duration.ofMinutes(20);
    /** Bir öğünün karbonhidratı yaklaşık bu süre emilmeye devam eder. */
    private static final Duration MEAL = Duration.ofHours(3);
    private static final int LOW = 70, VERY_LOW = 54, HIGH = 180, VERY_HIGH = 250;
    private static final int SENSOR_LOWEST = 40, SENSOR_HIGHEST = 400;
    /** mg/dL/dakika: oklu sensörlerde "düşüyor" ve "hızlı düşüyor" eşikleri. */
    private static final double FALLING = -1, FALLING_FAST = -2;
    private static final int LOOK_AHEAD_MINUTES = 30, SOON_LOW = 80;
    /** Hızlı etkili insülinin en etkili olduğu dakika. */
    private static final double PEAK = 75;

    static NowAdvice of(Instant now, List<Reading> readings, List<Event> events, DoseSettings settings, Ketone ketone, Question question) {
        return of(now, readings, events, settings, ketone, question, List.of());
    }

    /**
     * ketone: Bakım bölümündeki son 24 saatin son ölçümü, yoksa null.
     * openInsulin: bakım görevlerindeki, günlükte kaydı olmayan insülin (Tasks); varsa etkisi süren insülin bilinmiyor sayılır.
     */
    static NowAdvice of(Instant now, List<Reading> readings, List<Event> events, DoseSettings settings, Ketone ketone, Question question, List<String> openInsulin) {
        var notes = new ArrayList<String>();
        var reasons = new ArrayList<String>();
        var last = latest(now, readings, events);
        var fresh = last != null && !last.at().isBefore(now.minus(FRESH));
        var trend = last == null || !fresh ? null : trend(last, readings);
        var action = action(settings);
        var automatic = settings != null && settings.automatic() || automatic(events, now, action);

        // Etkisi süren insülin
        var active = new ArrayList<ActiveDose>();
        var activeUnits = 0.0;
        var unknown = 0;
        var duplicates = 0;
        for (var e : events) {
            if (!"insulin".equals(e.type()) || "basal".equals(e.delivery()) || CareRules.LONG_ACTING.equals(e.delivery()) || "recommended".equals(e.status())) continue;
            var at = CareRules.instant(e.effectiveAt());
            if (at.isAfter(now) || !at.isAfter(now.minus(action))) continue;
            if ("cancelled".equals(e.status()) && e.deliveredUnits() != null && e.deliveredUnits() == 0) continue;
            var units = CareRules.countedUnits(e, CareRules.day(e.effectiveAt()), now);
            if (units == null) {
                if (e.possibleDuplicateOf() != null) duplicates++;
                else unknown++;
                continue;
            }
            var remaining = units * remaining(Duration.between(at, now), action);
            activeUnits += remaining;
            active.add(new ActiveDose(e.effectiveAt(), units, hundredth(remaining)));
        }
        var known = unknown == 0 && duplicates == 0 && openInsulin.isEmpty();

        // Durum: rakamdan bağımsız, her zaman gösterilir.
        String level, title, advice;
        if (!fresh) {
            level = "UNKNOWN";
            title = last == null ? tr("Güncel şeker yok") : tr("Son ölçüm eski");
            advice = tr("Parmak ucundan ölçüp günlüğe girin veya telefonda Canlı sekmesinden ölçümleri günlüğe kaydedin. Kendinizi düşük hissediyorsanız beklemeden 15 g hızlı karbonhidrat alın.");
            reasons.add(tr("Son 10 dakikada şeker ölçümü yok."));
        } else if (last.mgDl() < LOW) {
            level = last.mgDl() < VERY_LOW ? "VERY_LOW" : "LOW";
            title = last.mgDl() < VERY_LOW ? tr("Çok düşük: hemen karbonhidrat alın") : tr("Düşük: şimdi karbonhidrat alın");
            advice = lowAction(automatic);
            if (last.mgDl() < VERY_LOW) advice += tr(" Bilinci kapalıysa veya yutamıyorsa ağızdan hiçbir şey vermeyin; glukagon uygulayın ve 112'yi arayın.");
            reasons.add(tr("Şeker düşük; önce düşüğü tedavi edin."));
        } else if (trend != null && last.mgDl() + trend * LOOK_AHEAD_MINUTES < LOW) {
            level = "FALLING";
            title = tr("Yarım saat içinde düşebilir");
            advice = tr("Hızlı karbonhidratı hazırlayın, 10–15 dakika sonra yeniden bakın. 70'in altına inerse: {0}", lowAction(automatic));
            reasons.add(tr("Şeker düşmeye gidiyor."));
        } else if (last.mgDl() > VERY_HIGH) {
            level = "VERY_HIGH";
            title = tr("Çok yüksek: önce ketona bakın");
            advice = tr("Kan ketonunu ölçün, su için. Pompa kullanıyorsanız seti ve kanülü kontrol edin; tıkalıysa düzeltmeyi kalemle verip seti değiştirin.");
        } else if (last.mgDl() > HIGH) {
            level = "HIGH";
            title = tr("Yüksek");
            advice = activeUnits >= 0.1 && known ? tr("Etkisi süren {0} ünite insülin var. Aşağıdaki hesap onu düşer; üst üste düzeltme yapmayın, 1–2 saat sonra yeniden bakın.", number(activeUnits))
                    : tr("Düzeltmenin gerekip gerekmediği aşağıdaki hesapta. Verdiyseniz 1–2 saat sonra yeniden bakın.");
        } else {
            level = "IN_RANGE";
            title = tr("Şeker aralıkta");
            var expected = settings == null || !known || recentMeal(events, now) ? last.mgDl()
                    : last.mgDl() - activeUnits * settings.at(now.atOffset(CareRules.TURKEY).toLocalTime()).mgDlPerUnit().doubleValue();
            advice = expected < LOW ? tr("Etkisi süren {0} ünite insülin, yemek yemezseniz şekeri 70'in altına indirebilir. Hızlı karbonhidratı yanınızda tutun, yarım saatte bir bakın.", number(activeUnits))
                    : tr("Yemek yemeyecekseniz şu anda bir şey yapmanız gerekmiyor.");
        }

        if (fresh && last.mgDl() >= LOW && lowSince(now.minus(AFTER_LOW), now, readings, events)) {
            reasons.add(tr("Son 15 dakikada şeker 70'in altındaydı. Toparlandığından emin olmak için 15 dakika sonra yeniden ölçün."));
        }
        // Eski yüksek ölçüm "keton yok" sayılmaz; engel ancak yeni ölçüm kaydedilince kalkar.
        var ketoneRaised = ketone != null && !"ok".equals(ketone.advice().level());
        if (ketoneRaised) {
            var measured = tr("{0}, kandaki keton {1} mmol/L: {2}.", ketone.at().substring(11, 16), number(ketone.ketoneMmolL().doubleValue()), ketone.advice().title());
            advice += tr(" {0} Bakım bölümündeki adımları izleyin.{1}", measured, (ketone.remeasureDue() ? tr(" Üzerinden 2 saat geçti, ketonu yeniden ölçüp kaydedin.") : ""));
            reasons.add(tr("{0} Bu durumda olağan hesap yetmez; Bakım bölümündeki adımları izleyin.", measured));
        }
        if ("present".equals(question.ketones()) && !ketoneRaised) {
            reasons.add(tr("Keton var. Bu durumda olağan hesap yetmez: hastalık günü planınızı uygulayın; kusma, karın ağrısı, derin nefes alma veya yüksek keton varsa hemen acile gidin."));
        }
        if (fresh && last.mgDl() > SENSOR_HIGHEST) reasons.add(tr("Sensör 400'ün üstünü ölçemiyor. Parmak ucundan ölçüp günlüğe girin."));
        if (fresh && trend != null && trend <= FALLING_FAST) reasons.add(tr("Şeker hızlı düşüyor."));
        if (automatic) reasons.add(tr("İnsülini kendisi ayarlayan bir sistem çalışıyor. Onun verdiği ve kıstığı insülin burada tam bilinmediği için doz rakamı güvenli olmaz; sistemin kendi hesaplayıcısını kullanın."));
        if (settings == null) reasons.add(tr("Doz ayarlarınız girilmemiş."));
        if (unknown > 0) reasons.add(tr("Son saatlerde miktarı bilinmeyen veya teyit bekleyen {0} insülin kaydı var.", unknown));
        if (duplicates > 0) reasons.add(tr("Son saatlerde {0} olası kopya doz var. Önce günlükten aynı doz mu, ayrı doz mu olduğunu inceleyin.", duplicates));
        reasons.addAll(openInsulin);
        if (!Boolean.TRUE.equals(question.dosesComplete())) reasons.add(tr("Son saatlerde verdiğiniz bütün dozların günlükte olduğunu onaylamadınız."));

        Dose dose = null;
        if (reasons.isEmpty()) {
            dose = dose(now, last, trend, events, settings, question, activeUnits, notes, reasons);
        }
        if (dose != null) {
            var ketoneNormal = "none".equals(question.ketones()) || ketone != null && CareRules.instant(ketone.at()).isAfter(now.minus(KETONE_FRESH));
            if (last.mgDl() > VERY_HIGH && !ketoneNormal) notes.add(tr("Ketonu ölçmeden bu dozla yetinmeyin; keton varsa hesap yeterli olmaz."));
            if (trend == null) notes.add(tr("Şekerin yönü bilinmiyor; düşüyorsa bu doz fazla gelebilir."));
            notes.add(tr("Son saatlerde egzersiz yaptıysanız, birazdan yapacaksanız veya alkol aldıysanız daha az insülin gerekebilir."));
        }
        return new NowAdvice(CareRules.iso(now), last == null ? null : new Current(last.mgDl(), CareRules.iso(last.at()), last.source(), trend == null ? null : Report.round(trend)),
                level, title, advice, known ? hundredth(activeUnits) : null, active, dose, dose == null ? reasons : List.of(), notes);
    }

    static Duration action(DoseSettings settings) {
        return settings == null ? Duration.ofHours(6) : Duration.ofSeconds(settings.actionHours().multiply(new BigDecimal(3600)).longValue());
    }

    private static Dose dose(Instant now, Reading last, Double trend, List<Event> events, DoseSettings settings, Question question, double activeUnits,
            List<String> notes, List<String> reasons) {
        var period = settings.at(now.atOffset(CareRules.TURKEY).toLocalTime());
        double grams = question.carbsG() == null ? 0 : question.carbsG().doubleValue();
        double ratio = period.gramsPerUnit().doubleValue(), factor = period.mgDlPerUnit().doubleValue();
        var steps = new ArrayList<String>();
        var meal = grams / ratio;
        if (grams > 0) steps.add(tr("Öğün: {0} g ÷ {1} = {2} ünite", number(grams), number(ratio), number(meal)));

        var falling = trend != null && trend <= FALLING;
        var difference = last.mgDl() - settings.targetMgDl();
        var correction = difference / factor;
        if (difference > 0 && last.mgDl() <= HIGH && grams == 0) {
            // Aralıktaki değere yalnız düzeltme için insülin verilmez.
            correction = 0;
            steps.add(tr("Düzeltme: şeker aralıkta ({0} mg/dL), gerekmiyor", last.mgDl()));
        } else if (difference > 0 && falling) {
            correction = 0;
            steps.add(tr("Düzeltme: şeker düşmekte olduğu için eklenmedi"));
        } else {
            steps.add(tr("Düzeltme: ({0} − {1}) ÷ {2} = {3} ünite", last.mgDl(), settings.targetMgDl(), number(factor), number(correction)));
        }

        // Aktif insülin önce düzeltmeden düşülür. Artanı yakındaki bir öğünü karşılıyor olabilir; öğün yoksa veya şeker düşüyorsa yeni öğünden de düşülür.
        var subtracted = recentMeal(events, now) && correction >= 0 && !falling ? Math.min(activeUnits, correction) : Math.min(activeUnits, Math.max(0, meal + correction));
        if (activeUnits >= 0.01) {
            steps.add(tr("Etkisi süren insülin: {0} ünite, bunun {1} ünitesi düşüldü", number(activeUnits), number(subtracted)));
            if (recentMeal(events, now) && activeUnits - subtracted >= 0.1) notes.add(tr("Etkisi süren insülinin kalanı son 3 saatteki öğüne sayıldı. O öğün yenmediyse bu doz fazla gelir."));
        }
        var total = Math.max(0, meal + correction - subtracted);
        var step = settings.stepUnits();
        // Kayan nokta payı: 1,2 ünite 1,1999 diye bir adım aşağı inmesin.
        var rounded = BigDecimal.valueOf(total + 1e-9).divide(step, 0, RoundingMode.FLOOR).multiply(step);
        if (rounded.compareTo(settings.maxUnits()) > 0) {
            reasons.add(tr("Hesap, girdiğiniz en yüksek dozu ({0} ünite) aşıyor. Karbonhidratı ve ayarları kontrol edin.", number(settings.maxUnits().doubleValue())));
            return null;
        }
        steps.add(tr("Sonuç: {0} ünite, {1} ünitelik adıma aşağı yuvarlandı: {2} ünite", number(total), number(step.doubleValue()), number(rounded.doubleValue())));
        if (difference < 0 && grams > 0) notes.add(tr("Şeker hedefin altında: önce yemeye başlayın, dozu öğünün başında verin."));
        return new Dose(rounded.doubleValue(), hundredth(meal), hundredth(correction), hundredth(subtracted), steps, CareRules.iso(last.at().plus(FRESH)));
    }

    private static boolean recentMeal(List<Event> events, Instant now) {
        return events.stream().anyMatch(e -> "meal".equals(e.type()) && !CareRules.instant(e.effectiveAt()).isBefore(now.minus(MEAL))
                && CareRules.instant(e.effectiveAt()).isBefore(now.minus(Duration.ofMinutes(15))));
    }

    /** ADA Standards of Care 2026, bölüm 6: 15 g, 15 dakika sonra yeniden ölçüm; otomatik sistemlerde 5–10 g. Çocuk miktarı: Sağlık Bakanlığı okul rehberi. */
    private static String lowAction(boolean automatic) {
        return tr("{0} 15 dakika sonra yeniden ölçün, hâlâ 70'in altındaysa tekrarlayın. Düzelene kadar insülin vermeyin.", (automatic ? tr("5–10 g hızlı karbonhidrat alın (otomatik sistem insülini kıstığı için az yeter; egzersiz sırasında veya öğün dozu fazla geldiyse 15 g).")
                : tr("15 g hızlı karbonhidrat alın: yaklaşık yarım bardak meyve suyu veya 4–5 kesme şeker. Küçük çocukta kilo başına 0,3 g.")));
    }

    private static boolean lowSince(Instant from, Instant now, List<Reading> readings, List<Event> events) {
        return readings.stream().anyMatch(r -> r.mgDl() < LOW && !r.at().isBefore(from) && !r.at().isAfter(now))
                || events.stream().anyMatch(e -> "fingerstick".equals(e.type()) && e.value() < LOW && !CareRules.instant(e.effectiveAt()).isBefore(from)
                        && !CareRules.instant(e.effectiveAt()).isAfter(now));
    }

    /** Sensör veya parmak ucu, hangisi yeniyse. */
    private static Reading latest(Instant now, List<Reading> readings, List<Event> events) {
        Reading last = null;
        for (var r : readings) if (!r.at().isAfter(now) && (last == null || !r.at().isBefore(last.at()))) last = r;
        for (var e : events) {
            if (!"fingerstick".equals(e.type())) continue;
            var at = CareRules.instant(e.effectiveAt());
            if (!at.isAfter(now) && (last == null || !at.isBefore(last.at()))) last = new Reading(at, e.value(), tr("Parmak ucu"));
        }
        return last;
    }

    /** Aynı sensörün son 20 dakikadaki en az üç ölçümünden; daha azı yön göstermez. */
    private static Double trend(Reading last, List<Reading> readings) {
        var source = readings.stream().filter(r -> !r.at().isAfter(last.at()) && r.at().isAfter(last.at().minus(TREND)))
                .reduce((a, b) -> b.at().isBefore(a.at()) ? a : b).map(Reading::source).orElse(null);
        var recent = readings.stream().filter(r -> r.source().equals(source) && !r.at().isAfter(last.at()) && r.at().isAfter(last.at().minus(TREND)))
                .filter(r -> r.mgDl() >= SENSOR_LOWEST && r.mgDl() <= SENSOR_HIGHEST).sorted(Comparator.comparing(Reading::at)).toList();
        if (recent.size() < 3) return null;
        var minutes = Duration.between(recent.getFirst().at(), recent.getLast().at()).toSeconds() / 60.0;
        return minutes < 9 ? null : (recent.getLast().mgDl() - recent.getFirst().mgDl()) / minutes;
    }

    private static boolean automatic(List<Event> events, Instant now, Duration action) {
        return events.stream().filter(e -> "insulin".equals(e.type()) && ("microbolus".equals(e.delivery()) || "loop".equals(e.source().kind())))
                .anyMatch(e -> CareRules.instant(e.effectiveAt()).isAfter(now.minus(action)));
    }

    /** Verilen dozun hâlâ etkisi süren payı; Loop ve OpenAPS'in kullandığı üstel eğri (https://github.com/LoopKit/Loop/issues/388). */
    static double remaining(Duration since, Duration action) {
        double t = since.toSeconds() / 60.0, end = action.toSeconds() / 60.0;
        if (t <= 0) return 1;
        if (t >= end) return 0;
        var tau = PEAK * (1 - PEAK / end) / (1 - 2 * PEAK / end);
        var a = 2 * tau / end;
        var s = 1 / (1 - a + (1 + a) * Math.exp(-end / tau));
        return Math.clamp(1 - s * (1 - a) * ((t * t / (tau * end * (1 - a)) - t / tau - 1) * Math.exp(-t / tau) + 1), 0, 1);
    }

    private static double hundredth(double value) {
        return Math.round(value * 100) / 100.0;
    }

    static String number(double value) {
        var rounded = hundredth(value);
        return (rounded == Math.rint(rounded) ? String.valueOf((long) rounded) : String.valueOf(rounded)).replace(".", Texts.decimal()).replace('-', '−');
    }
}
