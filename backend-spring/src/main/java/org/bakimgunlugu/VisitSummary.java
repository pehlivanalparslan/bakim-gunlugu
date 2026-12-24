package org.bakimgunlugu;

import static java.util.Comparator.comparing;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.bakimgunlugu.CareModel.CareRecord;
import org.bakimgunlugu.CareModel.CareView;

/**
 * Doktor randevusu için tek sayfa. Kayıtlardan kendiliğinden oluşur; kişinin seçmediği soru ve not, belge ve ailenin diğer notları girmez.
 * Eksik veri açıkça yazılır, yorum veya doz önerisi eklenmez.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
record VisitSummary(int days, String from, String to, String now, String name, List<String> questions, List<Section> sections) {
    record Section(String title, List<String> lines) {}

    static final int QUESTIONS = 3;
    private static final int LINES = 5;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM", Locale.of("tr"));

    static boolean isSelectedQuestion(CareRecord r) {
        return r.kind().equals("question") && Boolean.TRUE.equals(r.share());
    }

    static VisitSummary of(Report report, MealOutcomes meals, CareView care) {
        var first = LocalDate.parse(report.from());
        var records = care.records().stream().filter(r -> !CareRules.day(r.at()).isBefore(first)).toList();
        var sections = new ArrayList<Section>();
        sections.add(new Section("Şeker", glucose(report)));
        sections.add(new Section("Veri boşlukları", gaps(report, meals)));
        add(sections, "Tekrarlayan örüntüler", report.advice().stream().filter(a -> a.kind().equals("LOW") || a.kind().equals("HIGH")).map(a -> a.finding()).toList());
        sections.add(new Section("Öğünler ve bolus", meals(meals)));
        add(sections, "Kontroller", checkups(care));
        add(sections, "Cihaz, hastalık ve egzersiz", events(records, care));
        add(sections, "Beni zorlayanlar", records.stream().filter(r -> r.kind().equals("note") && Boolean.TRUE.equals(r.share())).limit(LINES)
                .map(r -> day(CareRules.day(r.at())) + ": " + r.text()).toList());
        var questions = care.records().stream().filter(VisitSummary::isSelectedQuestion).sorted(comparing((CareRecord r) -> CareRules.instant(r.at())).thenComparing(CareRecord::id))
                .limit(QUESTIONS).map(CareRecord::text).toList();
        var card = care.card().card();
        return new VisitSummary(report.days(), report.from(), report.to(), report.now(), card == null ? null : card.name(), questions, sections);
    }

    private static void add(List<Section> sections, String title, List<String> lines) {
        if (!lines.isEmpty()) sections.add(new Section(title, lines));
    }

    private static List<String> glucose(Report r) {
        if (r.bands().isEmpty()) return List.of("Bu dönemde sensör ölçümü yok.");
        var lines = new ArrayList<String>();
        var inRange = percentOf(r, "IN_RANGE");
        lines.add("Hedef aralıkta (%d–%d mg/dL) geçen süre %%%s; hedef en az %%%d.".formatted(r.target().lowMgDl(), r.target().highMgDl(), number(inRange), r.target().goalPercent())
                + (r.previous() == null ? "" : " Önceki dönemde %%%s.".formatted(number(r.previous().inRangePercent()))));
        lines.add("Altında %%%s, bunun içinde 54 mg/dL altında %%%s. Üstünde %%%s, bunun içinde 250 mg/dL üstünde %%%s.".formatted(
                number(percentOf(r, "LOW") + percentOf(r, "VERY_LOW")), number(percentOf(r, "VERY_LOW")),
                number(percentOf(r, "HIGH") + percentOf(r, "VERY_HIGH")), number(percentOf(r, "VERY_HIGH"))));
        lines.add("Ortalama %d mg/dL, değişkenlik %%%s.".formatted(Math.round(r.averageMgDl()), number(r.variationPercent()))
                + (r.estimatedA1cPercent() == null ? "" : " Sensöre göre tahmini A1c %%%s.".formatted(number(r.estimatedA1cPercent()))));
        return lines;
    }

    private static double percentOf(Report r, String code) {
        return r.bands().stream().filter(b -> b.code().equals(code)).mapToDouble(Report.Band::percent).sum();
    }

    private static List<String> gaps(Report r, MealOutcomes meals) {
        var lines = new ArrayList<String>();
        lines.add("Ölçülen süre %%%s; %d günün %d tanesinde ölçüm var.".formatted(number(r.coveragePercent()), r.days(), r.daysWithData())
                + (r.coveragePercent() < Report.ENOUGH_COVERAGE ? " Yüzde 70'in altında olduğu için sonuçlar yanıltabilir." : ""));
        var unmeasured = meals.meals().stream().filter(m -> m.state().equals("insufficient")).count();
        if (unmeasured > 0) lines.add(unmeasured + " öğünün sonrasında ölçüm eksik olduğu için yükseliş hesaplanmadı.");
        var noBolus = meals.meals().stream().filter(m -> m.bolus() == null).count();
        if (noBolus > 0) lines.add(noBolus + " öğünün yakınında miktarı bilinen bolus kaydı yok.");
        lines.add("Günlük insülin toplamı yazılmadı: bütün dozların günlükte olduğu bilinemez.");
        return lines;
    }

    private static List<String> meals(MealOutcomes meals) {
        if (meals.meals().isEmpty()) return List.of("Bu dönemde öğün kaydı yok.");
        var lines = new ArrayList<String>();
        lines.add("%d öğün kaydı, %d tanesinin yükselişi hesaplandı.".formatted(meals.meals().size(), meals.meals().stream().filter(m -> m.riseMgDl() != null).count()));
        if (meals.timing().early() != null) lines.add(meals.timing().text());
        meals.similar().stream().filter(s -> s.medianRiseMgDl() != null).sorted(comparing(MealOutcomes.Similar::medianRiseMgDl).reversed()).limit(3)
                .forEach(s -> lines.add("%s: %d öğünde ortanca yükseliş %d mg/dL.".formatted(s.name(), s.measured(), s.medianRiseMgDl())));
        return lines;
    }

    private static List<String> checkups(CareView care) {
        var lines = new ArrayList<String>();
        var a1c = care.records().stream().filter(r -> r.valuePercent() != null).limit(4).map(r -> "%" + number(r.valuePercent()) + " (" + day(CareRules.day(r.at())) + ")").toList();
        if (!a1c.isEmpty()) lines.add("HbA1c, en yeni önce: " + String.join(", ", a1c) + ".");
        var due = care.checkups().stream().filter(c -> c.status().equals("due") || c.status().equals("soon")).map(c -> Care.TESTS.get(c.test())).toList();
        if (!due.isEmpty()) lines.add("Zamanı gelen veya yaklaşan: " + String.join(", ", due) + ".");
        return lines;
    }

    private static List<String> events(List<CareRecord> records, CareView care) {
        var lines = new ArrayList<String>();
        Care.ITEMS.forEach((item, name) -> {
            var changes = records.stream().filter(r -> r.kind().equals("change") && item.equals(r.item())).toList();
            if (changes.size() < 2) return;
            var days = Duration.between(CareRules.instant(changes.getLast().at()), CareRules.instant(changes.getFirst().at())).toMinutes() / 1440.0 / (changes.size() - 1);
            lines.add("%s: %d değişim, ortalama %s günde bir.".formatted(name, changes.size(), number(Report.round(days))));
        });
        var ketones = records.stream().map(CareRecord::ketoneMmolL).filter(Objects::nonNull).toList();
        if (!ketones.isEmpty()) lines.add("%d keton ölçümü, en yükseği %s mmol/L.".formatted(ketones.size(), number(ketones.stream().max(BigDecimal::compareTo).orElseThrow())));
        var lows = records.stream().filter(r -> r.kind().equals("hypo")).toList();
        if (!lows.isEmpty()) lines.add("%d düşük şeker belirtisi kaydı, %d tanesi ağır (bilinç kaybı, nöbet veya başkasının yardımı).".formatted(
                lows.size(), lows.stream().filter(r -> Boolean.TRUE.equals(r.severe())).count()));
        var exercises = records.stream().filter(r -> r.kind().equals("exercise")).toList();
        if (!exercises.isEmpty()) lines.add("%d egzersiz kaydı, toplam %d dakika.".formatted(exercises.size(), exercises.stream().mapToInt(CareRecord::minutes).sum()));
        return lines;
    }

    private static String day(LocalDate day) {
        return DAY.format(day);
    }

    private static String number(Number value) {
        return new BigDecimal(value.toString()).stripTrailingZeros().toPlainString().replace('.', ',');
    }
}
