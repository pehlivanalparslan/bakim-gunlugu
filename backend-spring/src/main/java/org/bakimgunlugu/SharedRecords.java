package org.bakimgunlugu;

import static java.util.Comparator.comparing;
import static org.bakimgunlugu.Texts.tr;
import static org.bakimgunlugu.Texts.trKey;
import static org.bakimgunlugu.Texts.trOf;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.bakimgunlugu.Glucose.Reading;
import org.bakimgunlugu.Model.Event;
import org.bakimgunlugu.VisitSummary.Section;
import org.springframework.stereotype.Component;

/**
 * Randevuda uzmana gösterilecek kayıtlar, yalnız kişinin seçtiği bölümler. Kopyası çıkarılmaz: her açılışta günlükten okunur, bu yüzden
 * paylaşım bitince geriye bir şey kalmaz. Belge dosyaları, kişinin seçmediği notlar, sensör hesabı ve öteki kişiler hiçbir bölümde yoktur.
 */
@Component
class SharedRecords {
    /** needs: bölümü paylaşan kişinin kendisinin görebilmesi gereken kayıtlar. */
    record Part(String name, String description, List<Permission> needs) {}

    static final Map<String, Part> PARTS = new LinkedHashMap<>();
    static final List<Integer> DAYS = List.of(7, 14, 30, 90);
    private static final int MEASURES = 3;

    static {
        PARTS.put("summary", new Part(trKey("Randevu özeti"), trKey("Hedefte geçen süre, örüntüler, öğünler, kontroller ve seçtiğiniz sorular"),
                List.of(Permission.GLUCOSE, Permission.INSULIN, Permission.MEALS, Permission.HISTORY, Permission.CARE)));
        PARTS.put("daily", new Part(trKey("Günlük kayıtlar"), trKey("Gün gün şeker aralığı, öğünler ve verilen dozlar"),
                List.of(Permission.GLUCOSE, Permission.INSULIN, Permission.MEALS, Permission.HISTORY)));
        PARTS.put("health", new Part(trKey("Tahliller ve ölçümler"), trKey("Her tahlil ve ölçümün son {0} değeri. Yüklediğiniz belgeler paylaşılmaz"), List.of(Permission.HEALTH)));
        PARTS.put("card", new Part(trKey("Ad, kilo ve cihazlar"), trKey("Acil durum kartındaki ad, kilo, cihazlar ve notlar. Telefon numaraları paylaşılmaz"), List.of(Permission.CARD)));
    }

    private final ReportController reports;
    private final Diary diary;
    private final Care care;
    private final HealthFile health;

    SharedRecords(ReportController reports, Diary diary, Care care, HealthFile health) {
        this.reports = reports;
        this.diary = diary;
        this.care = care;
        this.health = health;
    }

    static String description(Part part) {
        return trOf(part.description(), MEASURES);
    }

    List<Section> of(List<String> parts, int days, Instant now) {
        var sections = new ArrayList<Section>();
        var view = care.view(now);
        for (var part : PARTS.keySet()) {
            if (!parts.contains(part)) continue;
            switch (part) {
                case "summary" -> {
                    var summary = reports.summary(days, Person.owner(""));
                    if (!summary.questions().isEmpty()) sections.add(new Section(tr("Sorular"), summary.questions()));
                    sections.addAll(summary.sections());
                }
                case "daily" -> sections.addAll(daily(days, now));
                case "health" -> sections.add(new Section(tr("Tahliller ve ölçümler"), health(now, view)));
                default -> sections.add(new Section(tr("Ad, kilo ve cihazlar"), card(view)));
            }
        }
        return sections;
    }

    private List<Section> daily(int days, Instant now) {
        var events = diary.events();
        var readings = reports.readings(days, now, events);
        var today = now.atOffset(CareRules.TURKEY).toLocalDate();
        var sections = new ArrayList<Section>();
        for (var i = 0; i < days; i++) {
            var day = today.minusDays(i);
            var lines = new ArrayList<String>();
            var values = readings.stream().filter(r -> day(r.at()).equals(day)).mapToInt(Reading::mgDl).summaryStatistics();
            if (values.getCount() > 0) lines.add(tr("Sensör: {0} ölçüm, ortalama {1}, en düşük {2}, en yüksek {3} mg/dL", values.getCount(), Math.round(values.getAverage()), values.getMin(), values.getMax()));
            events.stream().filter(e -> CareRules.day(e.effectiveAt()).equals(day) && !CareRules.instant(e.effectiveAt()).isAfter(now))
                    .sorted(comparing(e -> CareRules.instant(e.effectiveAt()))).map(SharedRecords::line).filter(Objects::nonNull).forEach(lines::add);
            if (!lines.isEmpty()) sections.add(new Section(DateTimeFormatter.ofPattern("d MMMM EEEE", Texts.locale()).format(day), lines));
        }
        if (sections.isEmpty()) return List.of(new Section(tr("Günlük kayıtlar"), List.of(tr("Bu dönemde kayıt yok."))));
        // Uzman eksik listeyi günlük toplam sanmasın.
        sections.addFirst(new Section(tr("Günlük kayıtlar"), List.of(tr("Pompa bazalı ve otomatik küçük dozlar listede yoktur. Bütün dozların günlükte olduğu bilinemez."))));
        return sections;
    }

    private static LocalDate day(Instant at) {
        return at.atOffset(CareRules.TURKEY).toLocalDate();
    }

    /** Verilmemiş veya miktarı bilinmeyen doz, verilmiş gibi yazılmaz. */
    private static String line(Event e) {
        var time = DateTimeFormatter.ofPattern("HH:mm").format(CareRules.instant(e.effectiveAt()).atOffset(CareRules.TURKEY)) + " ";
        return switch (e.type()) {
            case "meal" -> time + (e.consumedCarbsG() == null ? tr("Öğün: {0}, karbonhidratı bilinmiyor", e.name()) : tr("Öğün: {0}, {1} g karbonhidrat", e.name(), number(e.consumedCarbsG())));
            case "fingerstick" -> time + tr("Parmak ucu: {0} mg/dL", e.value());
            case "insulin" -> {
                var longActing = CareRules.LONG_ACTING.equals(e.delivery());
                if (!longActing && !"bolus".equals(e.delivery()) || !"completed".equals(e.status()) && !"partial".equals(e.status())) yield null;
                var dose = e.deliveredUnits() == null ? tr("miktarı bilinmiyor") : tr("{0} ünite", number(e.deliveredUnits()));
                yield time + (longActing ? tr("Uzun etkili insülin: {0}", dose) : tr("Bolus: {0}", dose)) + (e.possibleDuplicateOf() == null ? "" : " " + tr("(başka bir kaydın kopyası olabilir)"));
            }
            default -> null;
        };
    }

    private List<String> health(Instant now, CareModel.CareView view) {
        var lines = health.view(day(now), view.records()).series().stream().filter(s -> !s.group().equals("daily"))
                .map(s -> s.name() + ": " + String.join(", ", s.values().stream().limit(MEASURES)
                        .map(m -> number(m.value()) + (m.value2() == null ? "" : "/" + number(m.value2())) + " " + s.unit() + " (" + m.day() + ")").toList())).toList();
        return lines.isEmpty() ? List.of(tr("Tahlil veya ölçüm kaydı yok.")) : lines;
    }

    private static List<String> card(CareModel.CareView view) {
        var card = view.card().card();
        var lines = new ArrayList<String>();
        if (card != null) {
            if (filled(card.name())) lines.add(tr("Ad: {0}", card.name()));
            if (card.weightKg() != null) lines.add(tr("Kilo: {0} kg", number(card.weightKg())));
            if (filled(card.devices())) lines.add(tr("Cihazlar: {0}", card.devices()));
            if (filled(card.notes())) lines.add(tr("Not: {0}", card.notes()));
        }
        return lines.isEmpty() ? List.of(tr("Acil durum kartı doldurulmamış.")) : lines;
    }

    private static boolean filled(String text) {
        return text != null && !text.isBlank();
    }

    private static String number(Number value) {
        return new BigDecimal(value.toString()).stripTrailingZeros().toPlainString().replace(".", Texts.decimal());
    }
}
