package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import org.bakimgunlugu.CareModel.Ketone;
import org.bakimgunlugu.Glucose.Reading;
import org.bakimgunlugu.Model.Event;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Şu anki duruma göre öneri. Doz rakamı yalnız kişinin kendi girdiği değerlerden, adımları gösterilerek hesaplanır.
 * Güvenle hesaplanamıyorsa rakam yerine nedeni yazılır. Hiçbir cihaza komut gönderilmez.
 * rulesOnly: düşük, hızlı düşen, yeni toparlanmış veya bilinmeyen şekerde ve ketonda yalnız buradaki adımlar geçerlidir: "bir şey yapmanız gerekmiyor" yazılmaz, yapay zekaya sorulmaz.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
record NowAdvice(String now, Current glucose, String level, String title, String action, Double activeUnits, List<ActiveDose> activeDoses,
        Dose dose, List<String> noDose, List<String> notes, String basis, boolean rulesOnly) {

    /** changePerMinute: son 20 dakikanın eğimi, son 10 dakikada daha hızlı düşüyorsa onun eğimi, mg/dL/dakika; hesaplanamıyorsa yoktur. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Current(int mgDl, String at, String source, Double changePerMinute) {}

    record ActiveDose(String at, double units, double remainingUnits) {}

    /** covered: etkisi süren insülinin önceki öğünlere ait sayılan payı. unwritten: karbonhidratı yazılmadığı için pay ayrılamayan öğün var. */
    private record Active(double units, double covered, boolean unwritten) {
        double free() {
            return units - covered;
        }
    }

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
    /** Yükselişten düşüşe dönen şekerde uzun aralığın iki ucu birbirine yakın kalır; bu yüzden kısa aralığa da bakılır. */
    static final Duration TREND = Duration.ofMinutes(20), RECENT_TREND = Duration.ofMinutes(11);
    /** Pompayı okuyan telefonun saati bu kadar ileri olabilir (PumpEvents); o doz verilmiş sayılır. */
    private static final Duration CLOCK_SKEW = Duration.ofMinutes(5);
    /** Bir öğünün karbonhidratı yaklaşık bu süre emilmeye devam eder. */
    static final Duration MEAL = Duration.ofHours(3);
    /** Öğünün insülini sayılabilecek bolus: öğünden en çok bu kadar önce veya sonra. */
    private static final Duration BOLUS_BEFORE = Duration.ofMinutes(30), BOLUS_AFTER = Duration.ofHours(1);
    static final int LOW = 70, VERY_LOW = 54, HIGH = 180, VERY_HIGH = 250;
    static final int SENSOR_LOWEST = 40, SENSOR_HIGHEST = 400;
    /** mg/dL/dakika: oklu sensörlerde "düşüyor" ve "hızlı düşüyor" eşikleri. */
    private static final double FALLING = -1, FALLING_FAST = -2;
    private static final int LOOK_AHEAD_MINUTES = 30, SOON_LOW = 80;
    /** Hızlı etkili insülinin en etkili olduğu dakika. */
    private static final double PEAK = 75;

    static NowAdvice of(Instant now, List<Reading> readings, List<Event> events, DoseSettings settings, Ketone ketone, Question question) {
        return of(now, readings, events, settings, ketone, question, List.of(), List.of());
    }

    /**
     * ketone: Bakım bölümündeki son 24 saatin son ölçümü, yoksa null.
     * openInsulin: bakım görevlerindeki, günlükte kaydı olmayan insülin (Tasks) ve verisi geride kalan pompa (PumpEvents); varsa etkisi süren insülin bilinmiyor sayılır.
     * hypos: Bakım bölümüne yazılan düşük şeker belirtilerinin zamanları.
     */
    static NowAdvice of(Instant now, List<Reading> readings, List<Event> events, DoseSettings settings, Ketone ketone, Question question, List<String> openInsulin,
            List<Instant> hypos) {
        var notes = new ArrayList<String>();
        var reasons = new ArrayList<String>();
        var last = latest(now, readings, events);
        var fresh = last != null && !last.at().isBefore(now.minus(FRESH));
        var trend = last == null || !fresh ? null : trend(last, readings);
        var action = action(settings);
        var automatic = settings != null && settings.automatic() || automatic(events, now, action);

        // Etkisi süren insülin
        var doses = doses(events, now, action);
        var active = doses.list().stream().map(d -> new ActiveDose(CareRules.iso(d.at()), d.units(), hundredth(d.units() * remaining(Duration.between(d.at(), now), action)))).toList();
        var activeUnits = doses.list().stream().mapToDouble(d -> d.units() * remaining(Duration.between(d.at(), now), action)).sum();
        int unknown = doses.unknown(), duplicates = doses.duplicates();
        var insulin = settings == null ? new Active(activeUnits, 0, false) : active(activeUnits, active, events, settings, now, action);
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
            var expected = settings == null || !known ? last.mgDl()
                    : last.mgDl() - insulin.free() * settings.at(now.atOffset(CareRules.TURKEY).toLocalTime()).mgDlPerUnit().doubleValue();
            advice = expected < LOW ? tr("Etkisi süren {0} ünite insülin, yemek yemezseniz şekeri 70'in altına indirebilir. Hızlı karbonhidratı yanınızda tutun, yarım saatte bir bakın.", number(insulin.free()))
                    : "";
        }

        // Yapılacak bir şey varken aralıktaki şeker için "gerekmiyor" denmez; yerine o adım yazılır.
        var steps = new ArrayList<String>();
        var recentLow = fresh && last.mgDl() >= LOW && lowSince(now.minus(AFTER_LOW), now, readings, events);
        if (recentLow) {
            steps.add(tr("Son 15 dakikada şeker 70'in altındaydı. Toparlandığından emin olmak için 15 dakika sonra yeniden ölçün."));
        }
        var symptoms = hypos.stream().anyMatch(at -> !at.isBefore(now.minus(AFTER_LOW)) && !at.isAfter(now));
        if (symptoms) {
            steps.add(tr("Son 15 dakikada düşük şeker belirtisi yazılmış. Sensör gecikebilir; parmak ucundan ölçün ve 15 dakika sonra yeniden bakın."));
        }
        reasons.addAll(steps);
        // Eski yüksek ölçüm "keton yok" sayılmaz; engel ancak yeni ölçüm kaydedilince kalkar.
        var ketoneRaised = ketone != null && !"ok".equals(ketone.advice().level());
        var ketonePresent = "present".equals(question.ketones()) && !ketoneRaised;
        var fallingFast = trend != null && trend <= FALLING_FAST;
        if (ketonePresent) {
            steps.add(tr("Keton var. Bu durumda olağan hesap yetmez: hastalık günü planınızı uygulayın; kusma, karın ağrısı, derin nefes alma veya yüksek keton varsa hemen acile gidin."));
            reasons.add(steps.getLast());
        }
        // Yapılacak bir şey varken başlık sakin kalmaz. Düşük ve düşebilecek şekerin kendi başlığı önce gelir.
        if ((ketoneRaised || ketonePresent) && !List.of("VERY_LOW", "LOW", "FALLING").contains(level)) {
            title = ketoneTitle(level, ketoneRaised ? ketone : null);
        } else if ("IN_RANGE".equals(level)) {
            if (fallingFast) title = tr("Şeker hızlı düşüyor");
            else if (!steps.isEmpty()) title = tr("Şeker aralıkta, yeniden ölçün");
        }
        if (fallingFast) steps.add(tr("Şeker hızlı düşüyor. Hızlı karbonhidratı yanınızda tutun, 10–15 dakika sonra yeniden bakın."));
        if (advice.isEmpty()) {
            advice = !steps.isEmpty() ? String.join(" ", steps) : ketoneRaised ? "" : tr("Yemek yemeyecekseniz şu anda bir şey yapmanız gerekmiyor.");
        }
        if (ketoneRaised) {
            var measured = tr("{0}, kandaki keton {1} mmol/L: {2}.", ketone.at().substring(11, 16), number(ketone.ketoneMmolL().doubleValue()), ketone.advice().title());
            advice += tr(" {0} Bakım bölümündeki adımları izleyin.{1}", measured, (ketone.remeasureDue() ? tr(" Üzerinden 2 saat geçti, ketonu yeniden ölçüp kaydedin.") : ""));
            advice = advice.strip();
            reasons.add(tr("{0} Bu durumda olağan hesap yetmez; Bakım bölümündeki adımları izleyin.", measured));
        }
        if (fresh && last.mgDl() > SENSOR_HIGHEST) reasons.add(tr("Sensör 400'ün üstünü ölçemiyor. Parmak ucundan ölçüp günlüğe girin."));
        if (fallingFast) reasons.add(tr("Şeker hızlı düşüyor."));
        if (automatic) reasons.add(tr("İnsülini kendisi ayarlayan bir sistem çalışıyor. Onun verdiği ve kıstığı insülin burada tam bilinmediği için doz rakamı güvenli olmaz; sistemin kendi hesaplayıcısını kullanın."));
        if (settings == null) reasons.add(tr("Doz ayarlarınız girilmemiş."));
        if (unknown > 0) reasons.add(tr("Son saatlerde miktarı bilinmeyen veya teyit bekleyen {0} insülin kaydı var.", unknown));
        if (duplicates > 0) reasons.add(tr("Son saatlerde {0} olası kopya doz var. Günlükte açın: aynı dozsa fazla kaydı silin, ayrı dozsa bunu onaylayın.", duplicates));
        reasons.addAll(openInsulin);
        if (!Boolean.TRUE.equals(question.dosesComplete())) reasons.add(tr("Son saatlerde verdiğiniz bütün dozların günlükte olduğunu onaylamadınız."));

        Dose dose = null;
        if (reasons.isEmpty()) {
            dose = dose(now, last, trend, settings, question, insulin, notes, reasons);
        }
        if (dose != null) {
            var ketoneNormal = "none".equals(question.ketones()) || ketone != null && CareRules.instant(ketone.at()).isAfter(now.minus(KETONE_FRESH));
            if (last.mgDl() > VERY_HIGH && !ketoneNormal) notes.add(tr("Ketonu ölçmeden bu dozla yetinmeyin; keton varsa hesap yeterli olmaz."));
            if (trend == null) notes.add(tr("Şekerin yönü bilinmiyor; düşüyorsa bu doz fazla gelebilir."));
            notes.add(tr("Son saatlerde egzersiz yaptıysanız, birazdan yapacaksanız veya alkol aldıysanız daha az insülin gerekebilir."));
        }
        var rulesOnly = List.of("UNKNOWN", "VERY_LOW", "LOW", "FALLING").contains(level) || recentLow || symptoms || ketoneRaised || ketonePresent
                || last.mgDl() > SENSOR_HIGHEST || fallingFast;
        return new NowAdvice(CareRules.iso(now), last == null ? null : new Current(last.mgDl(), CareRules.iso(last.at()), last.source(), trend == null ? null : Report.round(trend)),
                level, title, advice, known ? hundredth(activeUnits) : null, active, dose, dose == null ? reasons : List.of(), notes, basis(now, last, events, settings, action), rulesOnly);
    }

    /** ketone: uyarı gerektiren kayıt; yoksa kişi yalnız "keton var" demiştir. */
    private static String ketoneTitle(String level, Ketone ketone) {
        if (ketone != null && "emergency".equals(ketone.advice().level())) return tr("Keton yüksek: acile gidin");
        // Keton normalken uyarı yalnız kusmadan gelir.
        var what = ketone == null ? tr("Keton var") : CareAdvice.raised(ketone.ketoneMmolL()) ? ketone.advice().title() : tr("Kusma var");
        return switch (level) {
            case "UNKNOWN" -> tr("{0}, güncel şeker yok", what);
            case "HIGH" -> tr("{0}, şeker yüksek", what);
            case "VERY_HIGH" -> tr("{0}, şeker çok yüksek", what);
            default -> tr("{0}, şeker aralıkta", what);
        };
    }

    /**
     * Hesabın dayandığı son ölçüm, dozlar, öğünler ve ayarların özeti. Zaman geçtikçe değil, kayıt değişince değişir; ekran, gösterdiği rakamın
     * eskidiğini bununla anlar.
     */
    private static String basis(Instant now, Reading last, List<Event> events, DoseSettings settings, Duration action) {
        var parts = new ArrayList<String>();
        for (var e : events) {
            var at = CareRules.instant(e.effectiveAt());
            if (fastInsulin(e) && at.isAfter(now.minus(action)) || "meal".equals(e.type()) && !at.isBefore(now.minus(MEAL))) {
                parts.add(String.join("|", e.id(), at.toString(), String.valueOf(e.status()), String.valueOf(e.deliveredUnits()), String.valueOf(e.consumedCarbsG()),
                        String.valueOf(e.possibleDuplicateOf())));
            }
        }
        parts.sort(null);
        parts.add(last == null ? "" : last.at() + "|" + last.mgDl());
        parts.add(settings == null ? "" : settings.targetMgDl() + "|" + settings.actionHours() + "|" + settings.stepUnits() + "|" + settings.maxUnits() + "|" + settings.at(now.atOffset(CareRules.TURKEY).toLocalTime()));
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(String.join("\n", parts).getBytes(StandardCharsets.UTF_8)), 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    record GivenDose(Instant at, double units) {}

    /** unknown: miktarı bilinmeyen veya teyit bekleyen kayıt, duplicates: olası kopya; ikisi de list içinde yoktur. */
    record GivenDoses(List<GivenDose> list, int unknown, int duplicates) {}

    /** Etkisi sürüyor olabilecek dozlar. */
    static GivenDoses doses(List<Event> events, Instant now, Duration action) {
        var list = new ArrayList<GivenDose>();
        int unknown = 0, duplicates = 0;
        for (var e : events) {
            if (!fastInsulin(e)) continue;
            var at = CareRules.instant(e.effectiveAt());
            if (at.isAfter(now.plus(CLOCK_SKEW)) || !at.isAfter(now.minus(action))) continue;
            if ("cancelled".equals(e.status()) && e.deliveredUnits() != null && e.deliveredUnits() == 0) continue;
            var units = CareRules.countedUnits(e, CareRules.day(e.effectiveAt()), now);
            if (units != null) list.add(new GivenDose(at, units));
            else if (e.possibleDuplicateOf() != null) duplicates++;
            else unknown++;
        }
        return new GivenDoses(list, unknown, duplicates);
    }

    /** Etkisi hesaba katılan insülin: bazal, uzun etkili ve yalnız önerilmiş doz değil. */
    private static boolean fastInsulin(Event e) {
        return "insulin".equals(e.type()) && !"basal".equals(e.delivery()) && !CareRules.LONG_ACTING.equals(e.delivery()) && !"recommended".equals(e.status());
    }

    static Duration action(DoseSettings settings) {
        return settings == null ? Duration.ofHours(6) : Duration.ofSeconds(settings.actionHours().multiply(new BigDecimal(3600)).longValue());
    }

    private static Dose dose(Instant now, Reading last, Double trend, DoseSettings settings, Question question, Active active,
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

        // Önce düzeltmeden düşülür. Önceki öğünlere ait sayılan payı yeni öğünden düşülmez; şeker düşüyorsa veya hedefin altındaysa hepsi düşülür.
        var needed = Math.max(0, meal + correction);
        var subtracted = correction < 0 || falling ? Math.min(active.units(), needed) : Math.max(Math.min(active.units(), correction), Math.min(active.free(), needed));
        if (active.units() >= 0.01) {
            var kept = Math.min(active.covered(), active.units() - subtracted);
            if (kept >= 0.01) steps.add(tr("Etkisi süren insülinin önceki öğüne sayılan payı: {0} ünite, düşülmedi", number(kept)));
            steps.add(tr("Etkisi süren insülin: {0} ünite, bunun {1} ünitesi düşüldü", number(active.units()), number(subtracted)));
            if (kept >= 0.1) notes.add(tr("Etkisi süren insülinin {0} ünitesi son 3 saatteki öğüne sayıldı. O öğün yenmediyse bu doz fazla gelir.", number(kept)));
            if (active.unwritten()) notes.add(tr("Son 3 saatteki bir öğünün karbonhidratı yazılmamış. Ne kadar insülinin o öğüne ait olduğu bilinmediği için ona pay ayrılmadı; doz az gelebilir."));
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

    /**
     * Etkisi süren insülinin ne kadarının son öğünlere ait olduğu. Bir öğün en çok kendi karbonhidratının gerektirdiği insülinin kalan etkisini, o da
     * yalnız yakınında verilen boluslardan alır: düşük için içilen meyve suyu, büyük bir düzeltme dozunu yeni hesaptan gizlemesin.
     * Az önce yazılan öğün şimdi hesaplanan öğün olabilir, sayılmaz.
     */
    private static Active active(double units, List<ActiveDose> doses, List<Event> events, DoseSettings settings, Instant now, Duration action) {
        var meals = events.stream().filter(e -> "meal".equals(e.type()) && !CareRules.instant(e.effectiveAt()).isBefore(now.minus(MEAL))
                && CareRules.instant(e.effectiveAt()).isBefore(now.minus(Duration.ofMinutes(15)))).toList();
        var near = new HashMap<Event, Double>();
        for (var d : doses) {
            var at = CareRules.instant(d.at());
            meals.stream().filter(m -> !at.isBefore(CareRules.instant(m.effectiveAt()).minus(BOLUS_BEFORE)) && !at.isAfter(CareRules.instant(m.effectiveAt()).plus(BOLUS_AFTER)))
                    .min(Comparator.comparing(m -> Duration.between(CareRules.instant(m.effectiveAt()), at).abs()))
                    .ifPresent(m -> near.merge(m, d.units() * remaining(Duration.between(at, now), action), Double::sum));
        }
        var covered = 0.0;
        for (var m : near.keySet()) {
            if (m.consumedCarbsG() == null) continue;
            var at = CareRules.instant(m.effectiveAt());
            var ratio = settings.at(at.atOffset(CareRules.TURKEY).toLocalTime()).gramsPerUnit().doubleValue();
            covered += Math.min(near.get(m), m.consumedCarbsG() / ratio * remaining(Duration.between(at, now), action));
        }
        return new Active(units, Math.min(units, covered), near.keySet().stream().anyMatch(m -> m.consumedCarbsG() == null));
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

    /** Aynı sensörün son 20 dakikadaki en az üç ölçümünden; daha azı yön göstermez. Son 10 dakikada daha hızlı düşüyorsa o geçerlidir. */
    private static Double trend(Reading last, List<Reading> readings) {
        var source = readings.stream().filter(r -> !r.at().isAfter(last.at()) && r.at().isAfter(last.at().minus(TREND)))
                .reduce((a, b) -> b.at().isBefore(a.at()) ? a : b).map(Reading::source).orElse(null);
        var recent = readings.stream().filter(r -> r.source().equals(source) && !r.at().isAfter(last.at()) && r.at().isAfter(last.at().minus(TREND)))
                .filter(r -> r.mgDl() >= SENSOR_LOWEST && r.mgDl() <= SENSOR_HIGHEST).sorted(Comparator.comparing(Reading::at)).toList();
        var whole = slope(recent);
        if (whole == null) return null;
        var from = recent.getLast().at().minus(RECENT_TREND);
        var end = slope(recent.stream().filter(r -> !r.at().isBefore(from)).toList());
        return end != null && end <= FALLING && end < whole ? end : whole;
    }

    static Double slope(List<Reading> readings) {
        if (readings.size() < 3) return null;
        var minutes = Duration.between(readings.getFirst().at(), readings.getLast().at()).toSeconds() / 60.0;
        return minutes < 9 ? null : (readings.getLast().mgDl() - readings.getFirst().mgDl()) / minutes;
    }

    static boolean automatic(List<Event> events, Instant now, Duration action) {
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
