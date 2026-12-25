package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.stream.IntStream;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Kişinin kendi girdiği doz hesabı değerleri; varsayılan yoktur. Kayıtlardan çıkan değer (DoseEstimate) ancak kişi uygularsa buraya yazılır.
 *
 * @param periods günün dilimleri, ilki 00:00'da başlar
 * @param targetMgDl düzeltmenin hedeflediği değer
 * @param actionHours insülinin etki süresi
 * @param stepUnits kalem veya pompanın verebildiği en küçük adım
 * @param maxUnits tek seferde hesaplanacak en yüksek doz
 * @param automatic insülini kendisi ayarlayan bir sistem (Loop, kapalı döngü) kullanılıyor
 */
record DoseSettings(List<Period> periods, Integer targetMgDl, BigDecimal actionHours, BigDecimal stepUnits, BigDecimal maxUnits, Boolean automatic) {
    /** 1 ünitenin karşıladığı karbonhidrat (g) ve düşürdüğü şeker (mg/dL). */
    record Period(String from, BigDecimal gramsPerUnit, BigDecimal mgDlPerUnit) {
        LocalTime start() {
            return LocalTime.parse(from);
        }
    }

    private static final int MAX_PERIODS = 12;
    private static final List<BigDecimal> STEPS = List.of(new BigDecimal("0.05"), new BigDecimal("0.1"), new BigDecimal("0.5"), BigDecimal.ONE);

    /** Sınırlar yazım hatasını yakalar; değerin kişiye uygun olduğunu göstermez. */
    void check() {
        require(periods != null && !periods.isEmpty() && periods.size() <= MAX_PERIODS, tr("1 ile 12 arasında saat dilimi girin"));
        LocalTime previous = null;
        for (var p : periods) {
            require(p != null && p.from() != null && p.from().matches("\\d{2}:\\d{2}"), tr("Dilim saati SS:DD biçiminde olmalı"));
            LocalTime start;
            try {
                start = p.start();
            } catch (DateTimeParseException e) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, tr("Dilim saati geçersiz"));
            }
            require(previous != null || start.equals(LocalTime.MIDNIGHT), tr("İlk dilim 00:00'da başlamalı"));
            require(previous == null || start.isAfter(previous), tr("Dilimler saat sırasında olmalı"));
            require(validGrams(p.gramsPerUnit()), tr("Karbonhidrat oranı 1 ünite için 1 ile 150 g arasında olmalı"));
            require(validFactor(p.mgDlPerUnit()), tr("Düzeltme faktörü 1 ünite için 5 ile 400 mg/dL arasında olmalı"));
            previous = start;
        }
        require(targetMgDl != null && targetMgDl >= 80 && targetMgDl <= 180, tr("Hedef şeker 80 ile 180 mg/dL arasında olmalı"));
        // Kısa süre, etkisi süren insülini gizler ve dozların üst üste binmesine yol açar: https://pmc.ncbi.nlm.nih.gov/articles/PMC4454113
        require(between(actionHours, "4", "8"), tr("İnsülinin etki süresi 4 ile 8 saat arasında olmalı"));
        require(stepUnits != null && STEPS.stream().anyMatch(s -> s.compareTo(stepUnits) == 0), tr("Doz adımı 0,05, 0,1, 0,5 veya 1 ünite olmalı"));
        require(between(maxUnits, "0.5", "50"), tr("En yüksek doz 0,5 ile 50 ünite arasında olmalı"));
        require(automatic != null, tr("Otomatik insülin veren bir sistem kullanıp kullanmadığınızı seçin"));
    }

    Period at(LocalTime time) {
        return periods.stream().filter(p -> !p.start().isAfter(time)).reduce((a, b) -> b).orElseThrow();
    }

    DoseSettings with(List<Period> next) {
        return new DoseSettings(next, targetMgDl, actionHours, stepUnits, maxUnits, automatic);
    }

    /** 10 ile 10,0 aynıdır. */
    boolean samePeriods(DoseSettings other) {
        return periods.size() == other.periods().size() && IntStream.range(0, periods.size()).allMatch(i -> {
            Period a = periods.get(i), b = other.periods().get(i);
            return a.from().equals(b.from()) && a.gramsPerUnit().compareTo(b.gramsPerUnit()) == 0 && a.mgDlPerUnit().compareTo(b.mgDlPerUnit()) == 0;
        });
    }

    static boolean validGrams(BigDecimal value) {
        return between(value, "1", "150");
    }

    static boolean validFactor(BigDecimal value) {
        return between(value, "5", "400");
    }

    private static boolean between(BigDecimal value, String min, String max) {
        return value != null && value.compareTo(new BigDecimal(min)) >= 0 && value.compareTo(new BigDecimal(max)) <= 0;
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
