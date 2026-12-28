package org.bakimgunlugu;

import static java.util.Comparator.comparing;
import static org.bakimgunlugu.Texts.tr;
import static org.bakimgunlugu.Texts.trKey;
import static org.bakimgunlugu.Texts.trOf;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bakimgunlugu.CareModel.CareRecord;
import org.bakimgunlugu.CareModel.Reminder;
import org.bakimgunlugu.CareModel.Supply;
import org.bakimgunlugu.CareModel.Todo;
import org.bakimgunlugu.CareModel.Trip;
import org.bakimgunlugu.CareModel.TripItem;
import org.bakimgunlugu.CareModel.TripPlan;
import org.bakimgunlugu.CareModel.TripStep;

/**
 * Seyahat hazırlığı: çanta listesi ve gün sırasında yapılacaklar. Gereken adet kullanım süresinden hesaplanır ve iki katı yazılır; ilaç ve
 * malzemeyi iki kat ve el bagajında taşımak CDC önerisidir (https://www.cdc.gov/diabetes/about/tips-for-traveling-with-diabetes.html).
 * İnsülin miktarı yalnız kişinin yazdığı günlük toplamdan çıkar, kayıtlardan tahmin edilmez: bütün dozların günlükte olduğu bilinemez.
 * Adımların günleri, seyahat danışması için 4-6 hafta diyen CDC Yellow Book'a göre seçildi; Türkiye içinde daha kısadır (uygulamanın seçimi).
 */
final class Trips {
    private Trips() {}

    private static final TripPlan UNKNOWN = new TripPlan(null, null, null, null);
    /** 3 ml'lik, mililitresinde 100 ünite olan kalem veya kartuş. Biri kırılırsa diye en az ikisi yazılır. */
    private static final int PEN_UNITS = 300;
    private static final Map<String, String> OTHERS = new LinkedHashMap<>();

    static {
        OTHERS.put("insulin", trKey("İnsülin: gerekeceğini düşündüğünüzün iki katı"));
        OTHERS.put("pen", trKey("Pompa bozulursa kalem ve iğne ucu, yanında yazılı kalem dozu planı"));
        OTHERS.put("meter", trKey("Yedek şeker ölçüm cihazı, çubuk ve parmak delici"));
        OTHERS.put("ketone", trKey("Keton ölçüm çubuğu"));
        OTHERS.put("sugar", trKey("Hızlı şeker ve atıştırmalık"));
        OTHERS.put("glucagon", trKey("Glukagon; yanınızdaki kişi yerini ve kullanımını bilsin"));
        OTHERS.put("cooler", trKey("İnsülin için soğutucu çanta; insülin buza değmesin, sıcak arabada kalmasın"));
        OTHERS.put("cabin", trKey("Uçakta insülin ve malzeme el bagajında; bagaja verilen insülin donabilir"));
        OTHERS.put("letter", trKey("Doktor raporu ve reçeteler"));
        OTHERS.put("charger", trKey("Telefon, alıcı ve pompa için şarj aleti, kablo ve pil"));
        OTHERS.put("card", trKey("Acil durum kartının güncel çıktısı"));
        OTHERS.put("clock", trKey("Saat farkı varsa bazal ve öğün saatleri doktorla konuşuldu"));
    }

    private static final Set<String> STEPS = Set.of("talk", "askLetter", "insurance", "sold", "airline", "stock", "nearby", "pack", "changes", "clockThere", "clockBack");
    static final Set<String> CODES;

    static {
        var codes = new HashSet<>(OTHERS.keySet());
        codes.addAll(Care.ITEMS.keySet());
        codes.addAll(STEPS);
        CODES = Set.copyOf(codes);
    }

    /** Dönüş günü geçmemiş seyahatler, en yakın önce. */
    static List<Trip> view(List<CareRecord> records, List<Supply> supplies, LocalDate today) {
        return records.stream().filter(r -> r.kind().equals("trip") && !r.endsOn().isBefore(today))
                .sorted(comparing(CareRecord::startsOn).thenComparing(CareRecord::id)).map(r -> trip(r, records, supplies, today)).toList();
    }

    /** Günü gelen hazırlık adımları; yola çıkınca hatırlatılmaz. */
    static List<Todo> todos(List<Trip> trips, LocalDate today) {
        return trips.stream().filter(t -> !t.startsOn().isBefore(today)).map(t -> new Todo("caution", todo(t))).filter(t -> t.text() != null).toList();
    }

    private static String todo(Trip t) {
        var due = t.steps().stream().filter(TripStep::due).count();
        return due == 0 ? null : tr("{0}: {1} hazırlık adımının günü geldi", t.name(), due);
    }

    /** Yola çıkmadan önceki her gün için tek bildirim. */
    static List<Reminder> reminders(List<Trip> trips) {
        var result = new ArrayList<Reminder>();
        for (var t : trips) {
            var days = new LinkedHashMap<LocalDate, List<TripStep>>();
            t.steps().stream().filter(s -> !s.done() && s.on().isBefore(t.startsOn())).forEach(s -> days.computeIfAbsent(s.on(), d -> new ArrayList<>()).add(s));
            days.forEach((day, steps) -> result.add(new Reminder("trip-" + t.recordId() + "-" + day, Care.morning(day), tr("{0}: hazırlık zamanı", t.name()),
                    steps.size() == 1 ? steps.getFirst().text() : tr("Bugün yapılacak {0} hazırlık adımı var. Bakım bölümündeki listeye bakın.", steps.size()))));
        }
        return result;
    }

    private static Trip trip(CareRecord r, List<CareRecord> records, List<Supply> supplies, LocalDate today) {
        var days = (int) ChronoUnit.DAYS.between(r.startsOn(), r.endsOn()) + 1;
        var done = r.done() == null ? List.<String>of() : r.done();
        var plan = r.plan() == null ? UNKNOWN : r.plan();
        var clock = TripClock.of(r.startsOn(), r.endsOn(), plan);
        var items = new ArrayList<TripItem>();
        var missing = new ArrayList<String>();
        var counted = false;
        for (var entry : Care.ITEMS.entrySet()) {
            var item = entry.getKey();
            var change = Care.lastChange(records, item).orElse(null);
            if (change == null) continue;
            var need = 2 * Math.ceilDiv(days, change.lastsDays());
            var boxes = supplies.stream().filter(s -> item.equals(s.item())).toList();
            // Seyahat bitmeden tarihi geçecek kutu sayılmaz.
            var usable = boxes.stream().filter(s -> s.expires() == null || !s.expires().isBefore(r.endsOn())).toList();
            var inBag = boxes.isEmpty() ? null : (Integer) usable.stream().filter(s -> "bag".equals(s.place())).mapToInt(Supply::remaining).sum();
            items.add(new TripItem(item, trOf(entry.getValue()), need, inBag, done.contains(item)));
            if (boxes.isEmpty()) continue;
            counted = true;
            var atStart = Math.max(0, usable.stream().mapToInt(Supply::remaining).sum() - changesBefore(change, today, r.startsOn()));
            if (atStart < need) missing.add(tr("{0} {1} adet", trOf(entry.getValue()), need - atStart));
        }
        OTHERS.forEach((code, text) -> {
            if (code.equals("cabin") && Boolean.FALSE.equals(plan.flight()) || code.equals("clock") && clock.known() && !clock.changes()) return;
            items.add(new TripItem(code, code.equals("insulin") && plan.insulinPerDay() != null ? insulin(days, plan.insulinPerDay()) : trOf(text), null, null, done.contains(code)));
        });
        return new Trip(r.id(), r.name(), r.startsOn(), r.endsOn(), days, plan.country(), plan.country() == null ? null : TravelZones.name(plan.country()), items,
                steps(r, records, plan, clock, stock(counted, missing), today, done), TripGuides.of(plan, clock),
                tr("Kurallar, yazılı kaynaklardan 28 Aralık 2026'da alındı; bir sağlık uzmanı incelemedi. Yola çıkmadan havayolunun ve havalimanının güncel kuralına bakın."));
    }

    private static String insulin(int days, int perDay) {
        var units = 2 * days * perDay;
        return tr("İnsülin: {0} gün × {1} ünite × 2 = {2} ünite, 300 ünitelik kalem veya kartuştan en az {3} adet. Hızlı ve uzun etkili ayrı kalemdeyse her birini ayrı sayın.",
                days, perDay, units, Math.max(2, Math.ceilDiv(units, PEN_UNITS)));
    }

    /** Yola çıkana kadar yapılacak değişimler; gecikmiş değişim bugün yapılacak sayılır. */
    private static int changesBefore(CareRecord change, LocalDate today, LocalDate start) {
        var due = CareRules.day(change.at()).plusDays(change.lastsDays());
        var first = due.isBefore(today) ? today : due;
        return first.isBefore(start) ? (int) Math.ceilDiv(ChronoUnit.DAYS.between(first, start), (long) change.lastsDays()) : 0;
    }

    private static String stock(boolean counted, List<String> missing) {
        if (!counted) return tr("Malzemeyi sayın, eksikleri tamamlayın. Stoğu Malzeme bölümüne yazarsanız eksik adet burada hesaplanır.");
        if (missing.isEmpty()) return tr("Sayılan malzeme, o güne kadarki kullanım düşülünce de iki katına yetiyor. Listedeki öbür malzemeyi de sayın.");
        return tr("Eksikleri tamamlayın: {0}. O güne kadar kullanılacaklar düşüldü.", String.join(", ", missing));
    }

    private static List<TripStep> steps(CareRecord r, List<CareRecord> records, TripPlan plan, TripClock clock, String stock, LocalDate today, List<String> done) {
        var abroad = plan.country() != null;
        var start = r.startsOn();
        var steps = new ArrayList<TripStep>();
        var add = (Step) (code, on, text) -> steps.add(new TripStep(code, on, text, done.contains(code), !on.isAfter(today) && !done.contains(code)));
        add.at("talk", start.minusDays(abroad ? 42 : 14), clock.changes() || !clock.known()
                ? tr("Diyabet ekibinizle görüşün: hastalık günü, cihaz bozulması ve saat farkında ne yapacağınızı yazılı alın.")
                : tr("Diyabet ekibinizle görüşün: hastalık günü ve cihaz bozulması için ne yapacağınızı yazılı alın."));
        add.at("askLetter", start.minusDays(abroad ? 28 : 14), abroad
                ? tr("Doktordan rapor ve reçete isteyin, İngilizcesini de alın: tanı, ilaçların etken madde adı, iğne, pompa ve sensör yazsın.")
                : tr("Doktordan rapor ve reçete isteyin: tanı, ilaçların etken madde adı, iğne, pompa ve sensör yazsın."));
        if (abroad) {
            add.at("insurance", start.minusDays(28), tr("Seyahat sağlık sigortası yaptırın; tip 1 diyabetin kapsamda olduğunu yazılı doğrulatın."));
            add.at("sold", start.minusDays(28), tr("İnsülininizin {0} içinde satılıp satılmadığını ve oradaki adını öğrenin.", TravelZones.name(plan.country())));
        }
        if (Boolean.TRUE.equals(plan.flight())) {
            add.at("airline", start.minusDays(14), tr("Havayoluna insülin, iğne ve üzerinizdeki cihazlarla uçacağınızı bildirin; istenen belgeyi ve kabin kuralını sorun."));
        }
        add.at("stock", start.minusDays(14), stock);
        add.at("nearby", start.minusDays(7), tr("Kalacağınız yere en yakın hastane ve eczaneyi ve oranın acil yardım numarasını yazın; kâğıtta da dursun."));
        var changes = changes(r, records);
        if (!changes.isEmpty()) add.at("changes", start.minusDays(1), tr("Yolculuk günü değişecekler: {0}. Yedeğini elinizin altına koyun.", String.join(", ", changes)));
        add.at("pack", start.minusDays(1), tr("Çantayı aşağıdaki listeyle hazırlayın; biri kaybolursa diye malzemeyi iki çantaya bölün."));
        if (clock.changes()) {
            add.at("clockThere", start, tr("Varınca pompanın ve ölçüm cihazının saatini, ekibinizle kararlaştırdığınız gibi ayarlayın."));
            add.at("clockBack", r.endsOn(), tr("Dönünce pompanın ve ölçüm cihazının saatini Türkiye saatine geri alın."));
        }
        steps.sort(comparing(TripStep::on));
        return steps;
    }

    private interface Step {
        void at(String code, LocalDate on, String text);
    }

    /** Değişimler süresinde yapılırsa gidiş gününe denk gelen parçalar. */
    private static List<String> changes(CareRecord trip, List<CareRecord> records) {
        return Care.ITEMS.entrySet().stream().filter(e -> Care.lastChange(records, e.getKey()).filter(c -> {
            var days = ChronoUnit.DAYS.between(CareRules.day(c.at()), trip.startsOn());
            return days > 0 && days % c.lastsDays() == 0;
        }).isPresent()).map(e -> trOf(e.getValue())).toList();
    }

}
