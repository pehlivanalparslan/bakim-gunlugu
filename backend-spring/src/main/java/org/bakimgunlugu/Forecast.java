package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.bakimgunlugu.Glucose.Reading;
import org.bakimgunlugu.Model.Event;

/**
 * Şekerin yakın gelecekteki tahmini seyri. Yalnız gösterilir: doz hesabına ve uyarılara girmez.
 * Yöntem Loop'un yayımladığı toplamsal tahmindir (https://loopkit.github.io/loopdocs/operation/algorithm/prediction): son yönün
 * 20 dakikada sönen etkisi, kalan insülin ve emilmekte olan karbonhidrat. Loop'un geçmişe bakan düzeltmesi benzetimde hatayı
 * artırdığı için alınmadı. Hata ölçümleri README'de.
 * Kayıtlar eksik veya belirsizse yalnız yön kullanılır ve çizgi kısalır. Telefonlardaki kısa karşılığı: Forecast.kt ve Forecast.swift.
 *
 * @param method records: yön, insülin ve karbonhidrat. trend: yalnız yön. none: çizilmez, nedeni missing içindedir
 * @param points 5 dakikada bir; ilki ölçümden 5 dakika sonradır
 * @param missing tahminin neden kısa olduğu veya çizilmediği
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
record Forecast(String method, Start start, List<Point> points, List<String> used, List<String> missing) {
    record Start(String at, int mgDl) {}

    /** low ve high: benzetimde on ölçümün sekizinin kaldığı aralık. */
    record Point(int minutes, int mgDl, int low, int high) {}

    private static final int STEP = 5, TREND_MINUTES = 30, RECORD_MINUTES = 60;
    /** Karbonhidratın emilmeye başlaması ve bitmesi. */
    private static final int CARB_DELAY = 10;
    /** Etkinin büyüklüğü bu kadar ilerisine bakılarak ölçülür; aralık buna göre genişler. */
    private static final int EFFECT_MINUTES = 120, LARGEST_EFFECT = 100;

    /** Dozların veya öğünlerin verilen ana kadarki toplam etkisi, mg/dL. */
    private interface Effect {
        double until(Instant time);
    }

    static Forecast of(Instant now, List<Reading> readings, List<Event> events, DoseSettings settings, List<String> openInsulin) {
        var last = readings.stream().filter(r -> !r.at().isAfter(now)).max(Comparator.comparing(Reading::at)).orElse(null);
        if (last == null || last.at().isBefore(now.minus(NowAdvice.FRESH))) return none(tr("Son 10 dakikada şeker ölçümü yok."));
        if (last.mgDl() < NowAdvice.LOW) return none(tr("Şeker düşük; önce düşüğü tedavi edin."));
        if (last.mgDl() > NowAdvice.SENSOR_HIGHEST) return none(tr("Değer sensörün ölçebildiği aralığın dışında."));
        var slope = NowAdvice.slope(readings.stream().filter(r -> r.source().equals(last.source()) && !r.at().isAfter(last.at())
                && r.at().isAfter(last.at().minus(NowAdvice.TREND)) && r.mgDl() >= NowAdvice.SENSOR_LOWEST && r.mgDl() <= NowAdvice.SENSOR_HIGHEST)
                .sorted(Comparator.comparing(Reading::at)).toList());
        if (slope == null) return none(tr("Yönü görmek için son 20 dakikada en az üç ölçüm gerekir."));

        var start = new Start(CareRules.iso(last.at()), last.mgDl());
        var used = new ArrayList<String>();
        used.add(tr("son 20 dakikanın yönü"));
        var missing = new ArrayList<String>();
        var action = NowAdvice.action(settings);
        var doses = NowAdvice.doses(events, now, action);
        var meals = events.stream().filter(e -> "meal".equals(e.type())).filter(e -> {
            var at = CareRules.instant(e.effectiveAt());
            return !at.isAfter(now) && at.isAfter(now.minus(NowAdvice.MEAL).minusSeconds(CARB_DELAY * 60));
        }).toList();
        if (settings == null) missing.add(tr("Doz ayarlarınız girilmemiş."));
        if (settings != null && settings.automatic() || NowAdvice.automatic(events, now, action)) {
            missing.add(tr("İnsülini kendisi ayarlayan sistemin bundan sonra ne yapacağı bilinmiyor."));
        }
        if (doses.unknown() + doses.duplicates() > 0) missing.add(tr("Son saatlerde miktarı belirsiz insülin kaydı var."));
        missing.addAll(openInsulin);
        if (meals.stream().anyMatch(e -> e.consumedCarbsG() == null)) missing.add(tr("Son 3 saatteki bir öğünün karbonhidratı yazılmamış."));
        if (!missing.isEmpty()) return new Forecast("trend", start, points(last, slope, TREND_MINUTES, time -> 0, TREND_BAND), used, missing);

        var effects = new ArrayList<Effect>();
        double units = 0, grams = 0;
        for (var d : doses.list()) {
            var factor = settings.at(d.at().atOffset(CareRules.TURKEY).toLocalTime()).mgDlPerUnit().doubleValue();
            effects.add(time -> -d.units() * factor * (1 - NowAdvice.remaining(Duration.between(d.at(), time), action)));
            units += d.units() * NowAdvice.remaining(Duration.between(d.at(), now), action);
        }
        for (var m : meals) {
            var at = CareRules.instant(m.effectiveAt());
            var period = settings.at(at.atOffset(CareRules.TURKEY).toLocalTime());
            var carbs = m.consumedCarbsG();
            var rise = carbs * period.mgDlPerUnit().doubleValue() / period.gramsPerUnit().doubleValue();
            effects.add(time -> rise * absorbed(Duration.between(at, time)));
            grams += carbs * (1 - absorbed(Duration.between(at, now)));
        }
        used.add(tr("etkisi süren {0} ünite insülin", NowAdvice.number(units)));
        used.add(tr("emilmekte olan {0} g karbonhidrat", Math.round(grams)));
        used.add(tr("girdiğiniz K/İ ve İDF"));
        Effect all = time -> effects.stream().mapToDouble(e -> e.until(time)).sum();
        return new Forecast("records", start, points(last, slope, RECORD_MINUTES, all, band(all, last.at())), used, missing);
    }

    private static Forecast none(String reason) {
        return new Forecast("none", null, List.of(), List.of(), List.of(reason));
    }

    /** Yön ilk adımda tam, 20. dakikada sıfır ağırlıktadır; insülin ve karbonhidrat onun yerini alır. */
    private static List<Point> points(Reading last, double slope, int minutes, Effect effect, double[] band) {
        var result = new ArrayList<Point>();
        double value = last.mgDl(), before = effect.until(last.at());
        for (var minute = STEP; minute <= minutes; minute += STEP) {
            var weight = Math.min(1, (minute - STEP) / 15.0);
            var after = effect.until(last.at().plusSeconds(minute * 60L));
            value += slope * STEP * (1 - weight) + (after - before) * weight;
            before = after;
            var half = at(band, minute);
            result.add(new Point(minute, whole(value), whole(value - half), whole(value + half)));
        }
        return result;
    }

    private static int whole(double value) {
        return (int) Math.round(Math.clamp(value, NowAdvice.SENSOR_LOWEST, NowAdvice.SENSOR_HIGHEST));
    }

    /** Aralığın yarısının tutulduğu dakikalar. */
    private static final int[] BAND_MINUTES = {0, 5, 15, 30, 60};
    private static final double[] TREND_BAND = {0, 4, 14, 22, 36};

    /** Etki büyüdükçe öğün ve doz bilgisindeki hata da büyür. */
    private static double[] band(Effect effect, Instant from) {
        var size = 0.0;
        for (var minute = STEP; minute <= EFFECT_MINUTES; minute += STEP) {
            size += Math.abs(effect.until(from.plusSeconds(minute * 60L)) - effect.until(from.plusSeconds((minute - STEP) * 60L)));
        }
        size = Math.min(size, LARGEST_EFFECT);
        return new double[] {0, 5, 12 + 0.1 * size, 16 + 0.4 * size, 22 + 0.8 * size};
    }

    private static double at(double[] band, int minute) {
        var i = 1;
        while (BAND_MINUTES[i] < minute) i++;
        var part = (double) (minute - BAND_MINUTES[i - 1]) / (BAND_MINUTES[i] - BAND_MINUTES[i - 1]);
        return band[i - 1] + part * (band[i] - band[i - 1]);
    }

    /** Emilen pay: LoopKit'in parçalı doğrusal eğrisi; hız sürenin %15'ine kadar artar, %50'sinden sonra azalır. */
    static double absorbed(Duration since) {
        var x = Math.clamp((since.toSeconds() / 60.0 - CARB_DELAY) / NowAdvice.MEAL.toMinutes(), 0, 1);
        double rise = 0.15, fall = 0.5, top = 2 / (1 + fall - rise);
        if (x < rise) return top * x * x / (2 * rise);
        if (x < fall) return top * (x - rise / 2);
        return top * (fall - rise / 2 + (x - fall) * (1 - (x - fall) / (2 * (1 - fall))));
    }
}
