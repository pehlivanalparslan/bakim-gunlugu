package org.bakimgunlugu;

import static java.util.Comparator.comparing;
import static org.bakimgunlugu.Texts.tr;
import static org.bakimgunlugu.Texts.trOf;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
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

    static boolean isSelectedQuestion(CareRecord r) {
        return r.kind().equals("question") && Boolean.TRUE.equals(r.share());
    }

    static VisitSummary of(Report report, MealOutcomes meals, CareView care) {
        var first = LocalDate.parse(report.from());
        var records = care.records().stream().filter(r -> !CareRules.day(r.at()).isBefore(first)).toList();
        var sections = new ArrayList<Section>();
        sections.add(new Section(tr("Şeker"), glucose(report)));
        sections.add(new Section(tr("Veri boşlukları"), gaps(report, meals)));
        add(sections, tr("Tekrarlayan örüntüler"), report.advice().stream().filter(a -> a.kind().equals("LOW") || a.kind().equals("HIGH")).map(a -> a.finding()).toList());
        sections.add(new Section(tr("Öğünler ve bolus"), meals(meals)));
        add(sections, tr("Kontroller"), checkups(care));
        add(sections, tr("Cihaz, hastalık ve egzersiz"), events(records, care));
        add(sections, tr("Beni zorlayanlar"), records.stream().filter(r -> r.kind().equals("note") && Boolean.TRUE.equals(r.share())).limit(LINES)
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
        if (r.bands().isEmpty()) return List.of(tr("Bu dönemde sensör ölçümü yok."));
        var lines = new ArrayList<String>();
        var inRange = percentOf(r, "IN_RANGE");
        lines.add(tr("Hedef aralıkta ({0}–{1} mg/dL) geçen süre %{2}; hedef en az %{3}.{4}", r.target().lowMgDl(), r.target().highMgDl(), number(inRange), r.target().goalPercent(), (r.previous() == null ? "" : tr(" Önceki dönemde %{0}.", number(r.previous().inRangePercent())))));
        lines.add(tr("Altında %{0}, bunun içinde 54 mg/dL altında %{1}. Üstünde %{2}, bunun içinde 250 mg/dL üstünde %{3}.", number(percentOf(r, "LOW") + percentOf(r, "VERY_LOW")), number(percentOf(r, "VERY_LOW")), number(percentOf(r, "HIGH") + percentOf(r, "VERY_HIGH")), number(percentOf(r, "VERY_HIGH"))));
        lines.add(tr("Ortalama {0} mg/dL, değişkenlik %{1}.{2}", Math.round(r.averageMgDl()), number(r.variationPercent()), (r.estimatedA1cPercent() == null ? "" : tr(" Sensöre göre tahmini A1c %{0}.", number(r.estimatedA1cPercent())))));
        return lines;
    }

    private static double percentOf(Report r, String code) {
        return r.bands().stream().filter(b -> b.code().equals(code)).mapToDouble(Report.Band::percent).sum();
    }

    private static List<String> gaps(Report r, MealOutcomes meals) {
        var lines = new ArrayList<String>();
        lines.add(tr("Ölçülen süre %{0}; {1} günün {2} tanesinde ölçüm var.{3}", number(r.coveragePercent()), r.days(), r.daysWithData(), (r.coveragePercent() < Report.ENOUGH_COVERAGE ? tr(" Yüzde 70'in altında olduğu için sonuçlar yanıltabilir.") : "")));
        var unmeasured = meals.meals().stream().filter(m -> m.state().equals("insufficient")).count();
        if (unmeasured > 0) lines.add(tr("{0} öğünün sonrasında ölçüm eksik olduğu için yükseliş hesaplanmadı.", unmeasured));
        var noBolus = meals.meals().stream().filter(m -> m.bolus() == null).count();
        if (noBolus > 0) lines.add(tr("{0} öğünün yakınında miktarı bilinen bolus kaydı yok.", noBolus));
        lines.add(tr("Günlük insülin toplamı yazılmadı: bütün dozların günlükte olduğu bilinemez."));
        return lines;
    }

    private static List<String> meals(MealOutcomes meals) {
        if (meals.meals().isEmpty()) return List.of(tr("Bu dönemde öğün kaydı yok."));
        var lines = new ArrayList<String>();
        lines.add(tr("{0} öğün kaydı, {1} tanesinin yükselişi hesaplandı.", meals.meals().size(), meals.meals().stream().filter(m -> m.riseMgDl() != null).count()));
        if (meals.timing().early() != null) lines.add(meals.timing().text());
        meals.similar().stream().filter(s -> s.medianRiseMgDl() != null).sorted(comparing(MealOutcomes.Similar::medianRiseMgDl).reversed()).limit(3)
                .forEach(s -> lines.add(tr("{0}: {1} öğünde ortanca yükseliş {2} mg/dL.", s.name(), s.measured(), s.medianRiseMgDl())));
        return lines;
    }

    private static List<String> checkups(CareView care) {
        var lines = new ArrayList<String>();
        var a1c = care.records().stream().filter(r -> r.valuePercent() != null).limit(4).map(r -> tr("%{0}", number(r.valuePercent())) + " (" + day(CareRules.day(r.at())) + ")").toList();
        if (!a1c.isEmpty()) lines.add(tr("HbA1c, en yeni önce: {0}.", String.join(", ", a1c)));
        var due = care.checkups().stream().filter(c -> c.status().equals("due") || c.status().equals("soon")).map(c -> trOf(Care.TESTS.get(c.test()))).toList();
        if (!due.isEmpty()) lines.add(tr("Zamanı gelen veya yaklaşan: {0}.", String.join(", ", due)));
        return lines;
    }

    private static List<String> events(List<CareRecord> records, CareView care) {
        var lines = new ArrayList<String>();
        Care.ITEMS.forEach((item, name) -> {
            var changes = records.stream().filter(r -> r.kind().equals("change") && item.equals(r.item())).toList();
            if (changes.size() < 2) return;
            var days = Duration.between(CareRules.instant(changes.getLast().at()), CareRules.instant(changes.getFirst().at())).toMinutes() / 1440.0 / (changes.size() - 1);
            lines.add(tr("{0}: {1} değişim, ortalama {2} günde bir.", trOf(name), changes.size(), number(Report.round(days))));
        });
        var ketones = records.stream().map(CareRecord::ketoneMmolL).filter(Objects::nonNull).toList();
        if (!ketones.isEmpty()) lines.add(tr("{0} keton ölçümü, en yükseği {1} mmol/L.", ketones.size(), number(ketones.stream().max(BigDecimal::compareTo).orElseThrow())));
        var lows = records.stream().filter(r -> r.kind().equals("hypo")).toList();
        if (!lows.isEmpty()) lines.add(tr("{0} düşük şeker belirtisi kaydı, {1} tanesi ağır (bilinç kaybı, nöbet veya başkasının yardımı).", lows.size(), lows.stream().filter(r -> Boolean.TRUE.equals(r.severe())).count()));
        var exercises = records.stream().filter(r -> r.kind().equals("exercise")).toList();
        if (!exercises.isEmpty()) lines.add(tr("{0} egzersiz kaydı, toplam {1} dakika.", exercises.size(), exercises.stream().mapToInt(CareRecord::minutes).sum()));
        return lines;
    }

    private static String day(LocalDate day) {
        return DateTimeFormatter.ofPattern("d MMMM", Texts.locale()).format(day);
    }

    private static String number(Number value) {
        return new BigDecimal(value.toString()).stripTrailingZeros().toPlainString().replace(".", Texts.decimal());
    }
}
