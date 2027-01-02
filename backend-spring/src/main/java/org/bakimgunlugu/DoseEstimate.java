package org.bakimgunlugu;

import static java.util.Comparator.comparing;
import static org.bakimgunlugu.Texts.tr;
import static org.bakimgunlugu.Texts.trKey;
import static org.bakimgunlugu.Texts.trOf;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonValue;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.IntStream;
import org.bakimgunlugu.CareModel.CareRecord;
import org.bakimgunlugu.DoseSettings.Period;
import org.bakimgunlugu.Glucose.Reading;
import org.bakimgunlugu.Model.Event;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Karbonhidrat oranı (K/İ) ve düzeltme faktörünün (İDF) kişinin kendi kayıtlarından tahmini. Hiçbir ayarı kendisi değiştirmez;
 * kişi seçip uygulamadıkça doz hesabına girmez. Yöntem ve sınırlar README'dedir. Klinik olarak doğrulanmamıştır.
 *
 * <p>Düzeltmede İDF = şekerin düşüşü ÷ etki eden insülin. Öğünde 1 ÷ K/İ = (etki eden insülin + (son şeker − ilk şeker) ÷ İDF) ÷ karbonhidrat.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
record DoseEstimate(int days, String from, String to, String now, String blocked, List<Row> rows, List<Skipped> skipped, List<String> notes,
        List<Draft> draft, Previous previous) {

    enum Kind {
        CARBS(trKey("K/İ"), "g"), CORRECTION(trKey("İDF"), "mg/dL");

        final String title, unit;

        Kind(String title, String unit) {
            this.title = title;
            this.unit = unit;
        }

        @JsonValue
        String code() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /**
     * value: kayıtların gösterdiği değer; güvenle hesaplanamıyorsa yoktur, nedeni text içindedir.
     * offer: bir seferde uygulanabilecek değer; yalnız mevcut ayardan farklıysa vardır.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Row(String id, Kind kind, String title, String unit, BigDecimal current, BigDecimal value, BigDecimal offer, String text, List<Used> records) {
        /** Yapay zekanın değeri, uygulamanın önerdiği adımla aynı yönde ve en çok %10'dur; daha çok insülin yönünde uygulamanın önerisini aşamaz. */
        boolean accepts(BigDecimal to) {
            if (offer == null || current == null || !valid(to, kind) || towardsCurrent(to).compareTo(to) != 0) return false;
            return offer.compareTo(current) < 0 ? to.compareTo(offer) >= 0 && to.compareTo(current) < 0 : to.compareTo(current) > 0 && to.compareTo(most(current)) <= 0;
        }

        /** Mevcut ayara doğru yuvarlanır. */
        BigDecimal towardsCurrent(BigDecimal value) {
            return round(value, kind == Kind.CARBS ? TENTH : BigDecimal.ONE, current != null && value.compareTo(current) < 0 ? RoundingMode.CEILING : RoundingMode.FLOOR);
        }
    }

    /** Hesaba katılan kayıt. value: yalnız bu kayıttan çıkan değer; anlamlı değilse yoktur. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Used(String id, String at, String name, Double carbsG, double units, int startMgDl, int endMgDl, Double value) {}

    record Skipped(String text, int count) {}

    /** Ayar hiç girilmemişse formu dolduracak dilimler; hesaplanamayan değer boş kalır. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Draft(String from, BigDecimal gramsPerUnit, BigDecimal mgDlPerUnit) {}

    /** Son değişiklikten önceki dilimler; geri alınabilsin diye saklanır. */
    record Previous(String at, List<Period> periods) {}

    /** Kişinin ekranda görüp seçtiği değişiklik. ai: uygulamanın değil yapay zekanın önerdiği değer; aynı sınırlardan yeniden geçer. */
    record Change(String id, BigDecimal from, BigDecimal to, Boolean ai) {
        Change(String id, BigDecimal from, BigDecimal to) {
            this(id, from, to, null);
        }
    }

    record Changes(List<Change> changes) {}

    /** Kaydın neden kullanılmadığı; ekranda bu sırayla yazılır. */
    enum Reason {
        NO_CARBS(trKey("Karbonhidratı yazılmamış öğün")),
        SMALL(trKey("15 g'dan az karbonhidratlı öğün")),
        NO_BOLUS(trKey("Yakınında bolus kaydı olmayan öğün")),
        LOW(trKey("Sonrasında şeker 70'in altına inen kayıt")),
        AUTOMATIC(trKey("Otomatik sistemin insülin verdiği saatler")),
        UNKNOWN_INSULIN(trKey("Miktarı belirsiz veya günlükte kaydı olmayan insülin")),
        PUMP_GAP(trKey("Pompa kayıtları eksik veya henüz gelmemiş saatler")),
        OTHER_MEAL(trKey("Yakınında başka öğün olan kayıt")),
        OTHER_DOSE(trKey("Yakınında başka doz olan kayıt")),
        ILLNESS(trKey("Yüksek keton veya kusma olan günler")),
        EXERCISE(trKey("Egzersizle çakışan kayıt")),
        RISE(trKey("Düzeltmeden sonra şekeri yükselen kayıt; yazılmamış yemek olabilir")),
        GAP(trKey("Sensör ölçümü eksik kayıt")),
        /** Bakım kayıtlarını görme izni olmayana neden yazılmaz. */
        OTHER(trKey("Diğer nedenler"));

        final String text;

        Reason(String text) {
            this.text = text;
        }
    }

    private record Dose(Instant at, String id, Double units, boolean bolus, boolean automatic) {}

    /** Birlikte yazılan yiyecekler tek öğündür. carbs null: birinin miktarı bilinmiyor. */
    private record Food(Instant at, String id, String name, Double carbs) {}

    /** acted: aralıkta etki eden insülin. */
    record Sample(Instant at, String id, String name, Double carbs, double units, double acted, int start, int end) {
        double drop() {
            return start - end;
        }
    }

    /** raw değerin birimi: İDF'de mg/dL/ünite, K/İ'de ünite/g. Küçük ve büyük uçlar sıralansın diye K/İ ters tutulur. */
    record Measured(double median, double low, double high, double error) {}

    record Slot(LocalTime from, LocalTime until) {
        boolean has(Instant at) {
            var time = at.atOffset(CareRules.TURKEY).toLocalTime();
            return !time.isBefore(from) && (until == null || time.isBefore(until));
        }

        String title() {
            return from + "–" + (until == null ? "24:00" : until);
        }
    }

    static final int DAYS = 30;
    /** Ayar değiştikten sonra etkisi görülmeden yenisi önerilmez; çocuk hastanesi rehberi: rch.org.au/diabetes, Pump therapy: dose adjustment. */
    static final Duration WAIT = Duration.ofDays(3);
    private static final BigDecimal TENTH = new BigDecimal("0.1"), HALF = new BigDecimal("0.5");
    /** En az 5 kayıt, Tyler ve ark. 2020 (PMC7384292) düzeltme faktörü kuralıdır; en az 3 gün, tek bir günün sonucu belirlemesin diyedir. */
    static final int ENOUGH = 5, ENOUGH_DAYS = 3;
    /** Ortancanın standart hatası bundan büyükse kayıtlar birbirini tutmuyor demektir. */
    private static final double MAX_ERROR = 0.15;
    private static final int WINDOW = 240, MEAL_BEFORE = 180, TOGETHER = 20, MEAL_BOLUS = 30, NEAR_MEAL = 60;
    private static final int LONGEST_GAP = 30, END_MARGIN = 10, ILLNESS = 720;
    static final int EXERCISE_BEFORE = 120;
    private static final int LOW = 70, HIGH = 180, SENSOR_LOWEST = 40, SENSOR_HIGHEST = 400, UNEXPLAINED_RISE = 30;
    /** Önceki dozların payı bundan büyükse sonuç bu doza yazılamaz. */
    private static final double EARLIER_SHARE = 0.25;
    private static final double SMALLEST_MEAL = 15;
    private static final List<LocalTime> DAY_PARTS = List.of(LocalTime.MIDNIGHT, LocalTime.of(6, 0), LocalTime.of(11, 0), LocalTime.of(17, 0));
    private static final String ALL = "all";
    private static final List<String> NOTES = List.of(
            trKey("Bu bir tahmindir, klinik olarak doğrulanmamıştır. Siz uygulamadıkça doz hesabı değişmez."),
            trKey("Hesap bazalın doğru olduğunu varsayar. Şeker, yemek ve bolus olmadan da yükseliyor veya düşüyorsa önce bazal gözden geçirilmelidir."),
            trKey("Yazılmamış yemek ve doz, yanlış karbonhidrat miktarı, tıkalı set, steroid gibi ilaçlar sonucu bozabilir."),
            trKey("Diyabet ekibinizin verdiği değerden farklı bir değer uygulayacaksanız ekibinize de gösterin."));

    /** care: bakım kayıtları her zaman hesaba katılır; showCare false ise neden olarak yazılmaz. unrecorded: görevlerde bildirilip günlüğe yazılmamış insülin. pumpGaps: pompada ne verildiği bilinmeyen aralıklar. */
    static DoseEstimate of(Instant now, List<Reading> readings, List<Event> events, DoseSettings settings, Previous previous, List<CareRecord> care,
            boolean showCare, List<Instant> unrecorded, List<PumpGaps.Gap> pumpGaps) {
        var last = now.atOffset(CareRules.TURKEY).toLocalDate();
        var first = last.minusDays(DAYS - 1L);
        if (settings != null && settings.automatic()) {
            return new DoseEstimate(DAYS, first.toString(), last.toString(), CareRules.iso(now),
                    tr("İnsülini kendisi ayarlayan bir sistem kullanıyorsunuz. Onun verdiği ve kıstığı insülin burada tam bilinmediği için bu değerler kayıtlardan güvenle hesaplanamaz."),
                    List.of(), List.of(), List.of(), null, previous);
        }
        var found = new Finder(now, first.atStartOfDay().toInstant(CareRules.TURKEY), readings, events, NowAdvice.action(settings), care, showCare, unrecorded, pumpGaps).find();
        var slots = slots(settings);
        var waiting = previous != null && settings != null && CareRules.instant(previous.at()).plus(WAIT).isAfter(now);

        var corrections = slots.stream().map(s -> in(s, found.corrections)).toList();
        var correctionLows = slots.stream().map(s -> count(s, found.correctionLows)).toList();
        var same = settings == null || settings.periods().stream().allMatch(p -> p.mgDlPerUnit().compareTo(settings.periods().getFirst().mgDlPerUnit()) == 0);
        var bySlot = !same || corrections.stream().anyMatch(DoseEstimate::enough);
        var wholeDay = found.correctionLows.size();
        var pooled = factor(found.corrections, wholeDay);

        var rows = new ArrayList<Row>();
        for (var i = 0; i < slots.size(); i++) {
            var slot = slots.get(i);
            var period = settings == null ? null : settings.at(slot.from());
            var own = factor(corrections.get(i), correctionLows.get(i));
            var measured = own != null ? own : pooled;
            var factor = measured != null ? Double.valueOf(measured.median()) : period != null ? Double.valueOf(period.mgDlPerUnit().doubleValue()) : null;
            var source = measured != null ? tr("kayıtlardan çıkan") : tr("girdiğiniz");
            rows.add(meals(slot, in(slot, found.meals), count(slot, found.mealLows), factor, source, period == null ? null : period.gramsPerUnit(), waiting));
        }
        if (bySlot) {
            for (var i = 0; i < slots.size(); i++) {
                var current = settings == null ? null : settings.at(slots.get(i).from()).mgDlPerUnit();
                rows.add(row(id(Kind.CORRECTION, slots.get(i)), Kind.CORRECTION, slots.get(i).title(), corrections.get(i), correctionLows.get(i), 0, current, waiting));
            }
        } else {
            rows.add(row("correction-" + ALL, Kind.CORRECTION, tr("bütün gün"), found.corrections, wholeDay, 0,
                    settings == null ? null : settings.periods().getFirst().mgDlPerUnit(), waiting));
        }
        return new DoseEstimate(DAYS, first.toString(), last.toString(), CareRules.iso(now), null, rows,
                found.skipped.entrySet().stream().map(e -> new Skipped(trOf(e.getKey().text), e.getValue())).toList(), NOTES.stream().map(Texts::trOf).toList(),
                settings == null ? draft(slots, rows) : null, previous);
    }

    /** Seçilen değişikliklerle yeni ayarlar. Ekranda görülen değer artık önerilmiyorsa hiçbiri uygulanmaz. */
    DoseSettings apply(Changes chosen, DoseSettings settings) {
        if (chosen.changes() == null || chosen.changes().isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, tr("Uygulanacak değeri seçin"));
        var byId = new HashMap<String, BigDecimal>();
        for (var c : chosen.changes()) {
            var row = c == null ? null : rows.stream().filter(r -> r.id().equals(c.id())).findFirst().orElse(null);
            if (settings == null || row == null || row.offer() == null || c.from() == null || c.to() == null
                    || row.current().compareTo(c.from()) != 0 || (Boolean.TRUE.equals(c.ai()) ? !row.accepts(c.to()) : row.offer().compareTo(c.to()) != 0)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, tr("Kayıtlar veya ayarlar değişti. Yeni sonuca bakıp yeniden seçin"));
            }
            byId.put(c.id(), c.to());
        }
        var whole = byId.get("correction-" + ALL);
        // Tek dilimli ayar yalnız bir saat için değişiyorsa gün bölünür; öteki saatler aynı kalır.
        var starts = byId.size() == 1 && whole != null ? settings.periods().stream().map(Period::start).toList() : slots(settings).stream().map(Slot::from).toList();
        var periods = starts.stream().map(from -> {
            var old = settings.at(from);
            return new Period(from.toString(), byId.getOrDefault("carbs-" + from, old.gramsPerUnit()),
                    whole != null ? whole : byId.getOrDefault("correction-" + from, old.mgDlPerUnit()));
        }).toList();
        return settings.with(periods);
    }

    static List<Slot> slots(DoseSettings settings) {
        var starts = settings == null || settings.periods().size() == 1 ? DAY_PARTS : settings.periods().stream().map(Period::start).toList();
        return IntStream.range(0, starts.size()).mapToObj(i -> new Slot(starts.get(i), i + 1 < starts.size() ? starts.get(i + 1) : null)).toList();
    }

    private static String id(Kind kind, Slot slot) {
        return kind.code() + "-" + slot.from();
    }

    private static List<Sample> in(Slot slot, List<Sample> samples) {
        return samples.stream().filter(s -> slot.has(s.at())).toList();
    }

    private static int count(Slot slot, List<Instant> times) {
        return (int) times.stream().filter(slot::has).count();
    }

    static boolean enough(List<Sample> samples) {
        return samples.size() >= ENOUGH && samples.stream().map(s -> s.at().atOffset(CareRules.TURKEY).toLocalDate()).distinct().count() >= ENOUGH_DAYS;
    }

    /**
     * Düşükle biten kayıtlar ölçülemez, ama atılınca geriye insülinin az geldiği kayıtlar kalır ve sonuç insülini artırma yönüne kayar.
     * Bu yüzden düşük görülen saatte o yönde değer verilmez.
     */
    static boolean lowsMatter(int lows, int used) {
        return lows >= 2 || lows > 0 && lows * 5 >= used + lows;
    }

    /** K/İ hesabında kullanılabilecek İDF; güvenilir değilse null. */
    static Measured factor(List<Sample> samples, int lows) {
        if (!enough(samples) || lowsMatter(lows, samples.size())) return null;
        return consistent(measure(samples, Kind.CORRECTION, 0));
    }

    private static Measured consistent(Measured m) {
        return m.low() > 0 && m.error() <= MAX_ERROR * m.median() ? m : null;
    }

    private static double raw(Sample s, Kind kind, double factor) {
        return kind == Kind.CORRECTION ? s.drop() / s.acted() : (s.acted() - s.drop() / factor) / s.carbs();
    }

    private static Measured measure(List<Sample> samples, Kind kind, double factor) {
        var values = samples.stream().mapToDouble(s -> raw(s, kind, factor)).sorted().toArray();
        double low = quantile(values, 0.25), high = quantile(values, 0.75);
        // Ortancanın standart hatası, normal dağılımda yaklaşık 0,93 × çeyrekler arası fark ÷ √n.
        return new Measured(quantile(values, 0.5), low, high, 0.93 * (high - low) / Math.sqrt(values.length));
    }

    private static double quantile(double[] sorted, double part) {
        var place = part * (sorted.length - 1);
        var below = (int) place;
        return below + 1 == sorted.length ? sorted[below] : sorted[below] + (place - below) * (sorted[below + 1] - sorted[below]);
    }

    private static Row meals(Slot slot, List<Sample> samples, int lows, Double factor, String source, BigDecimal current, boolean waiting) {
        if (factor == null) {
            return new Row(id(Kind.CARBS, slot), Kind.CARBS, tr("K/İ, {0}", slot.title()), Kind.CARBS.unit, current, null, null,
                    tr("Öğünden önceki ve sonraki şeker farkını hesaba katmak için İDF gerekir. İDF'yi doz ayarlarına girin veya kayıtlardan çıkması için düzeltme kayıtları biriksin."),
                    List.of());
        }
        var row = row(id(Kind.CARBS, slot), Kind.CARBS, slot.title(), samples, lows, factor, current, waiting);
        return row.value() == null ? row : new Row(row.id(), row.kind(), row.title(), row.unit(), row.current(), row.value(), row.offer(),
                tr("{0} Hesapta {1} İDF kullanıldı: {2} mg/dL.", row.text(), source, NowAdvice.number(Math.round(factor))), row.records());
    }

    private static Row row(String id, Kind kind, String when, List<Sample> samples, int lows, double factor, BigDecimal current, boolean waiting) {
        var used = samples.stream().sorted(comparing(Sample::at).reversed()).map(s -> used(s, kind, factor)).toList();
        var lowText = lows == 0 ? "" : tr(" Bu saatlerde {0} kayıttan sonra şeker 70'in altına indi.", lows);
        BigDecimal value = null, offer = null;
        String text;
        if (!enough(samples)) {
            text = tr("En az {0} farklı günden {1} uygun {2} gerekir; şu an {3} var.{4}", ENOUGH_DAYS, ENOUGH, kind == Kind.CARBS ? tr("öğün") : tr("düzeltme"), samples.size(), lowText);
            return new Row(id, kind, tr("{0}, {1}", trOf(kind.title), when), kind.unit, current, null, null, text, used);
        }
        var m = consistent(measure(samples, kind, factor));
        if (m == null) {
            text = tr("{0} kayıt var, ama sonuçları birbirinden çok farklı; güvenilir bir değer çıkmıyor.{1}", samples.size(), lowText);
            return new Row(id, kind, tr("{0}, {1}", trOf(kind.title), when), kind.unit, current, null, null, text, used);
        }
        var estimate = shown(m.median(), kind);
        // Küçük K/İ ve küçük İDF daha çok insülin demektir.
        var stronger = current == null || estimate < current.doubleValue();
        if (stronger && lowsMatter(lows, samples.size())) {
            text = tr("Bu saatlerde {0} kayıttan sonra şeker 70'in altına indi. Bu kayıtlar ölçülemediği için sonuç insülini fazla gösterebilir; değer verilmiyor.", lows);
            return new Row(id, kind, tr("{0}, {1}", trOf(kind.title), when), kind.unit, current, null, null, text, used);
        }
        // Yukarı yuvarlama daha az insülin yönündedir.
        value = round(BigDecimal.valueOf(estimate), kind == Kind.CARBS ? TENTH : BigDecimal.ONE, RoundingMode.CEILING);
        if (!valid(value, kind)) {
            return new Row(id, kind, tr("{0}, {1}", trOf(kind.title), when), kind.unit, current, null, null, tr("Çıkan değer olağan sınırların dışında; kayıtları kontrol edin."), used);
        }
        double a = shown(m.low(), kind), b = shown(m.high(), kind);
        text = tr("{0} kayıttan. Kayıtların yarısı {1} ile {2} {3} arasında.{4}", samples.size(), NowAdvice.number(tenth(Math.min(a, b))), NowAdvice.number(tenth(Math.max(a, b))), kind.unit, lowText);
        if (current == null) return new Row(id, kind, tr("{0}, {1}", trOf(kind.title), when), kind.unit, null, value, null, text, used);

        var now = kind == Kind.CARBS ? 1 / current.doubleValue() : current.doubleValue();
        if (Math.abs(m.median() - now) > Math.max(0.05 * now, 1.5 * m.error())) offer = offer(BigDecimal.valueOf(estimate), current, kind);
        if (offer == null) text += tr(" Şu anki ayarınızla uyumlu.");
        else if (waiting) {
            offer = null;
            text += tr(" Ayarınızdan farklı, ama oranlar son 3 gün içinde değişti. Etkisi görülmeden yeni değişiklik önerilmez.");
        } else {
            text += (stronger ? tr(" Uygularsanız doz artar.") : tr(" Uygularsanız doz azalır."));
            if (estimate < least(current).doubleValue() || estimate > most(current).doubleValue()) text += tr(" Bir seferde en çok %10 değişir; 3 gün sonra yeniden bakın.");
        }
        return new Row(id, kind, tr("{0}, {1}", trOf(kind.title), when), kind.unit, current, value, offer, text, used);
    }

    /** Mevcut ayara doğru yuvarlanır ki %10 sınırı aşılmasın. Yuvarlayınca fark kalmıyorsa öneri yoktur. */
    private static BigDecimal offer(BigDecimal estimate, BigDecimal current, Kind kind) {
        var limited = estimate.max(least(current)).min(most(current));
        var step = kind == Kind.CORRECTION ? BigDecimal.ONE : limited.compareTo(BigDecimal.TEN) < 0 ? TENTH : limited.compareTo(new BigDecimal(20)) < 0 ? HALF : BigDecimal.ONE;
        var offer = round(limited, step, estimate.compareTo(current) < 0 ? RoundingMode.CEILING : RoundingMode.FLOOR);
        var changed = Integer.signum(offer.compareTo(current)) == Integer.signum(estimate.compareTo(current));
        return changed && valid(offer, kind) ? offer : null;
    }

    /** WAIT ile aynı rehber: bir seferde en çok %10. */
    private static BigDecimal least(BigDecimal current) {
        return current.multiply(new BigDecimal("0.9"));
    }

    private static BigDecimal most(BigDecimal current) {
        return current.multiply(new BigDecimal("1.1"));
    }

    private static BigDecimal round(BigDecimal value, BigDecimal step, RoundingMode mode) {
        // Kayan nokta artığı bir adım kaydırmasın.
        return value.setScale(6, RoundingMode.HALF_UP).divide(step, 0, mode).multiply(step).setScale(step.scale(), RoundingMode.UNNECESSARY);
    }

    private static boolean valid(BigDecimal value, Kind kind) {
        return kind == Kind.CARBS ? DoseSettings.validGrams(value) : DoseSettings.validFactor(value);
    }

    private static double shown(double raw, Kind kind) {
        return kind == Kind.CARBS ? 1 / raw : raw;
    }

    private static double tenth(double value) {
        return Math.round(value * 10) / 10.0;
    }

    private static Used used(Sample s, Kind kind, double factor) {
        var raw = raw(s, kind, factor);
        var value = raw <= 0 ? null : shown(raw, kind);
        return new Used(s.id(), CareRules.iso(s.at()), s.name(), s.carbs(), Math.round(s.units() * 1000) / 1000.0, s.start(), s.end(),
                value == null || value > 999 ? null : tenth(value));
    }

    private static List<Draft> draft(List<Slot> slots, List<Row> rows) {
        if (rows.stream().allMatch(r -> r.value() == null)) return null;
        return slots.stream().map(s -> new Draft(s.from().toString(), value(rows, id(Kind.CARBS, s)),
                rows.stream().anyMatch(r -> r.id().endsWith(ALL)) ? value(rows, "correction-" + ALL) : value(rows, id(Kind.CORRECTION, s)))).toList();
    }

    private static BigDecimal value(List<Row> rows, String id) {
        return rows.stream().filter(r -> r.id().equals(id)).findFirst().map(Row::value).orElse(null);
    }

    /** Dönemdeki öğün ve düzeltmelerden, sonucu tek bir doza yazılabilenleri ayırır. */
    static final class Finder {
        final List<Sample> meals = new ArrayList<>(), corrections = new ArrayList<>();
        /** Yüksek keton veya kusma günlerindeki, başka engeli olmayan düzeltmeler. Tahmine girmez, atlananlarda da sayılır. */
        final List<Sample> illCorrections = new ArrayList<>();
        final List<Instant> mealLows = new ArrayList<>(), correctionLows = new ArrayList<>();
        final Map<Reason, Integer> skipped = new EnumMap<>(Reason.class);

        private final Instant now, first;
        private final Duration action;
        private final List<Reading> readings;
        private final List<Instant> lows = new ArrayList<>();
        private final List<Dose> doses = new ArrayList<>();
        private final List<Food> foods;
        private final List<CareRecord> care;
        private final boolean showCare;
        private final List<Instant> unrecorded;
        private final List<PumpGaps.Gap> pumpGaps;

        Finder(Instant now, Instant first, List<Reading> readings, List<Event> events, Duration action, List<CareRecord> care, boolean showCare, List<Instant> unrecorded,
                List<PumpGaps.Gap> pumpGaps) {
            this.now = now;
            this.first = first;
            this.action = action;
            this.care = care;
            this.showCare = showCare;
            this.unrecorded = unrecorded;
            this.pumpGaps = pumpGaps;
            this.readings = readings.stream().filter(r -> !r.at().isAfter(now)).sorted(comparing(Reading::at)).toList();
            var from = first.minus(Duration.ofDays(1));
            var recent = events.stream().filter(e -> !CareRules.instant(e.effectiveAt()).isBefore(from) && !CareRules.instant(e.effectiveAt()).isAfter(now))
                    .sorted(comparing((Event e) -> CareRules.instant(e.effectiveAt())).thenComparing(Event::id)).toList();
            for (var r : this.readings) if (r.mgDl() < LOW) lows.add(r.at());
            for (var r : care) if (r.kind().equals("hypo")) lows.add(CareRules.instant(r.at()));
            var eaten = new ArrayList<Food>();
            for (var e : recent) {
                var at = CareRules.instant(e.effectiveAt());
                switch (e.type()) {
                    case "fingerstick" -> {
                        if (e.value() < LOW) lows.add(at);
                    }
                    case "insulin" -> dose(e, at);
                    case "meal" -> eat(eaten, new Food(at, e.id(), e.name(), e.consumedCarbsG()));
                    default -> { }
                }
            }
            foods = eaten;
        }

        private static void eat(List<Food> eaten, Food next) {
            var last = eaten.isEmpty() ? null : eaten.getLast();
            if (last == null || last.at().plus(Duration.ofMinutes(TOGETHER)).isBefore(next.at())) {
                eaten.add(next);
                return;
            }
            var name = last.name() == null ? next.name() : next.name() == null ? last.name() : last.name() + ", " + next.name();
            eaten.set(eaten.size() - 1, new Food(last.at(), last.id(), name, last.carbs() == null || next.carbs() == null ? null : last.carbs() + next.carbs()));
        }

        private void dose(Event e, Instant at) {
            var automatic = "loop".equals(e.source().kind()) || "microbolus".equals(e.delivery());
            if ("recommended".equals(e.status()) || CareRules.LONG_ACTING.equals(e.delivery()) || "basal".equals(e.delivery()) && !automatic) return;
            if ("cancelled".equals(e.status()) && e.deliveredUnits() != null && e.deliveredUnits() == 0) return;
            var units = CareRules.countedUnits(e, CareRules.day(e.effectiveAt()), now);
            if (units != null && units <= 0) return;
            doses.add(new Dose(at, e.id(), units, "bolus".equals(e.delivery()), automatic));
        }

        Finder find() {
            for (var food : foods) if (!food.at().isBefore(first)) meal(food);
            return findCorrections();
        }

        Finder findCorrections() {
            for (var dose : doses) if (dose.bolus() && !dose.at().isBefore(first)) correction(dose);
            return this;
        }

        private void meal(Food food) {
            var end = food.at().plus(Duration.ofMinutes(WINDOW));
            if (end.plus(Duration.ofMinutes(END_MARGIN)).isAfter(now)) return;
            var own = doses.stream().filter(d -> d.bolus() && within(d.at(), food.at(), MEAL_BOLUS)).toList();
            if (own.isEmpty()) {
                skip(Reason.NO_BOLUS);
                return;
            }
            var start = own.getFirst().at().isBefore(food.at()) ? own.getFirst().at() : food.at();
            if (between(lows, start, end)) {
                mealLows.add(food.at());
                skip(Reason.LOW);
                return;
            }
            if (food.carbs() == null) skip(Reason.NO_CARBS);
            else if (food.carbs() < SMALLEST_MEAL) skip(Reason.SMALL);
            else sample(food.at(), food.id(), food.name(), food.carbs(), own, start, end, near(start, end), meals);
        }

        /** Yalnız şeker yüksekken, yemekten ayrı yapılan bolus düzeltmedir. */
        private void correction(Dose dose) {
            var start = dose.at();
            var end = start.plus(Duration.ofMinutes(WINDOW));
            if (end.plus(Duration.ofMinutes(END_MARGIN)).isAfter(now) || foods.stream().anyMatch(f -> within(f.at(), start, NEAR_MEAL))) return;
            var near = near(start, end);
            var from = startValue(near, start);
            if (from == null || from <= HIGH) return;
            if (between(lows, start, end)) {
                correctionLows.add(start);
                skip(Reason.LOW);
                return;
            }
            sample(start, dose.id(), null, null, List.of(dose), start, end, near, corrections);
        }

        private void sample(Instant at, String id, String name, Double carbs, List<Dose> own, Instant start, Instant end, List<Reading> near, List<Sample> into) {
            var reason = problem(at, carbs, own, start, end);
            if (reason != null) {
                skip(reason);
                if (carbs != null || !ill(at) || exercised(at) || reason != Reason.ILLNESS && reason != Reason.OTHER) return;
                into = illCorrections;
            }
            var counted = reason == null;
            Integer from = startValue(near, start), to = endValue(near, end);
            if (from == null || to == null || hasGap(near, start, end)) {
                if (counted) skip(Reason.GAP);
                return;
            }
            if (carbs == null && rises(near, start, end)) {
                if (counted) skip(Reason.RISE);
                return;
            }
            double acted = 0, earlier = 0;
            for (var d : doses) {
                if (d.at().isAfter(end) || !d.at().isAfter(start.minus(action))) continue;
                var part = d.units() * (NowAdvice.remaining(Duration.between(d.at(), start), action) - NowAdvice.remaining(Duration.between(d.at(), end), action));
                acted += part;
                if (!own.contains(d)) earlier += part;
            }
            if (earlier > EARLIER_SHARE * acted) {
                if (counted) skip(Reason.OTHER_DOSE);
                return;
            }
            into.add(new Sample(at, id, name, carbs, own.stream().mapToDouble(Dose::units).sum(), acted, from, to));
        }

        private Reason problem(Instant at, Double carbs, List<Dose> own, Instant start, Instant end) {
            var acting = doses.stream().filter(d -> d.at().isAfter(start.minus(action)) && !d.at().isAfter(end)).toList();
            if (acting.stream().anyMatch(Dose::automatic)) return Reason.AUTOMATIC;
            if (acting.stream().anyMatch(d -> d.units() == null) || between(unrecorded, start.minus(action), end)) return Reason.UNKNOWN_INSULIN;
            if (pumpGaps.stream().anyMatch(g -> g.touches(start.minus(action), end))) return Reason.PUMP_GAP;
            if (foods.stream().anyMatch(f -> !(carbs != null && f.at().equals(at)) && f.at().isAfter(start.minus(Duration.ofMinutes(MEAL_BEFORE))) && f.at().isBefore(end))) {
                return Reason.OTHER_MEAL;
            }
            if (acting.stream().anyMatch(d -> !d.at().isBefore(start) && !own.contains(d))) return Reason.OTHER_DOSE;
            if (ill(at)) return showCare ? Reason.ILLNESS : Reason.OTHER;
            if (exercised(at)) return showCare ? Reason.EXERCISE : Reason.OTHER;
            return null;
        }

        boolean ill(Instant at) {
            return care.stream().anyMatch(r -> r.kind().equals("ketone") && within(at, CareRules.instant(r.at()), ILLNESS)
                    && (CareAdvice.raised(r.ketoneMmolL()) || Boolean.TRUE.equals(r.vomiting())));
        }

        /** Egzersiz düzeltmenin veya öğünün ölçüldüğü saatlere ya da hemen öncesine denk geliyor. */
        private boolean exercised(Instant at) {
            return care.stream().filter(r -> r.kind().equals("exercise")).anyMatch(r -> {
                var minutes = Duration.between(at, CareRules.instant(r.at())).toMinutes();
                return minutes + r.minutes() >= -EXERCISE_BEFORE && minutes <= WINDOW;
            });
        }

        private void skip(Reason reason) {
            skipped.merge(reason, 1, Integer::sum);
        }

        private List<Reading> near(Instant start, Instant end) {
            return MealOutcomes.near(readings, start, (int) Duration.between(start, end).toMinutes() + END_MARGIN);
        }

        private static Integer startValue(List<Reading> near, Instant start) {
            var before = near.stream().filter(r -> !r.at().isAfter(start) && within(r.at(), start, 15)).reduce((a, b) -> b);
            return before.or(() -> near.stream().filter(r -> r.at().isAfter(start) && within(r.at(), start, 10)).findFirst())
                    .map(Reading::mgDl).filter(Finder::measurable).orElse(null);
        }

        private static Integer endValue(List<Reading> near, Instant end) {
            var values = near.stream().filter(r -> within(r.at(), end, END_MARGIN)).mapToDouble(Reading::mgDl).sorted().toArray();
            if (values.length == 0) return null;
            var middle = (int) Math.round(quantile(values, 0.5));
            return measurable(middle) ? middle : null;
        }

        private static boolean measurable(int mgDl) {
            return mgDl >= SENSOR_LOWEST && mgDl <= SENSOR_HIGHEST;
        }

        private static boolean hasGap(List<Reading> near, Instant start, Instant end) {
            var last = start;
            for (var r : near) {
                if (!r.at().isAfter(start)) continue;
                if (Duration.between(last, r.at()).toMinutes() > LONGEST_GAP) return true;
                last = r.at();
            }
            return Duration.between(last, end).toMinutes() > LONGEST_GAP;
        }

        private static boolean rises(List<Reading> near, Instant start, Instant end) {
            var lowest = Integer.MAX_VALUE;
            for (var r : near) {
                if (r.at().isBefore(start) || r.at().isAfter(end)) continue;
                if (lowest != Integer.MAX_VALUE && r.mgDl() - lowest > UNEXPLAINED_RISE) return true;
                lowest = Math.min(lowest, r.mgDl());
            }
            return false;
        }

        private static boolean between(List<Instant> times, Instant from, Instant to) {
            return times.stream().anyMatch(t -> !t.isBefore(from) && !t.isAfter(to));
        }

        private static boolean within(Instant a, Instant b, int minutes) {
            return Duration.between(a, b).abs().compareTo(Duration.ofMinutes(minutes)) <= 0;
        }
    }
}
