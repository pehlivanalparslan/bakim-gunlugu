package org.bakimgunlugu;

import static java.util.Comparator.comparing;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Stream;
import org.bakimgunlugu.Model.Event;
import org.bakimgunlugu.Model.Gap;
import org.bakimgunlugu.Model.MergedRecord;
import org.bakimgunlugu.Model.PumpEvent;
import org.bakimgunlugu.Model.Summary;

/** Tekilleştirme ve teslim toplamı kuralları. */
public final class CareRules {
    private CareRules() {}

    /** Gün sınırları Türkiye saatine (sabit UTC+3) göredir. */
    public static final ZoneOffset TURKEY = ZoneOffset.ofHours(3);
    /** Kalemle verilen uzun etkili (bazal) insülin. Pompa bazalından ayrıdır; öğün veya düzeltme dozu sayılmaz. */
    static final String LONG_ACTING = "longActing";
    private static final Duration MATCH_WINDOW = Duration.ofMinutes(2);

    static Instant instant(String iso) {
        return OffsetDateTime.parse(iso).toInstant();
    }

    static String iso(Instant time) {
        return DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(time.atOffset(TURKEY));
    }

    static LocalDate day(String iso) {
        return instant(iso).atOffset(TURKEY).toLocalDate();
    }

    public static List<Event> reconcile(List<Event> events) {
        return reconcile(events, List.of());
    }

    /** Kullanıcının ayrı doz olduğunu onayladığı çiftler kopya sayılmaz. */
    public static List<Event> reconcile(List<Event> events, List<SeparateDoses> confirmed) {
        // Aynı kaynak ve olay kimliğiyle gelenlerden en son ulaşan geçerlidir.
        var latest = new LinkedHashMap<List<String>, Event>();
        for (var e : events) {
            latest.merge(List.of(e.source().name(), e.sourceEventId()), e,
                    (old, next) -> instant(next.receivedAt()).isBefore(instant(old.receivedAt())) ? old : next);
        }
        var result = new ArrayList<Event>();
        var groups = new ArrayList<List<Event>>();
        var byPumpEvent = new HashMap<PumpEvent, List<List<Event>>>();
        for (var e : latest.values()) {
            if (!"insulin".equals(e.type()) || e.pumpEvent() == null) {
                result.add(e);
                continue;
            }
            var candidates = byPumpEvent.computeIfAbsent(e.pumpEvent(), k -> new ArrayList<>());
            var match = candidates.stream().filter(g -> matches(g.getFirst(), e)).findFirst();
            if (match.isPresent()) match.get().add(e);
            else {
                var group = new ArrayList<>(List.of(e));
                groups.add(group);
                candidates.add(group);
            }
        }
        for (var g : groups) result.add(g.size() == 1 ? g.getFirst() : merge(g));
        markPossibleDuplicates(result, confirmed);
        result.sort(byTime(Event::effectiveAt).thenComparing(Event::id));
        return result;
    }

    /** Sıralama her karşılaştırmada zamanı yeniden okumasın; aylarca kayıtta sürenin çoğu buna gidiyordu. */
    private static Comparator<Event> byTime(Function<Event, String> field) {
        var read = new HashMap<String, Instant>();
        return comparing(e -> read.computeIfAbsent(field.apply(e), CareRules::instant));
    }

    private static boolean matches(Event a, Event b) {
        return a.delivery().equals(b.delivery()) && startsTogether(a, b);
    }

    /**
     * Pompa olay kimliği olmayan kayıt başka kaynaktaki bir dozun kopyası olabilir. Kesin olmadığı için
     * birleştirilmez: listede kalır, işaretlenir ve toplama katılmaz. Kullanıcı ikisinin ayrı doz olduğunu
     * onayladıysa sayılır; onay yalnız o çift içindir, üçüncü bir kayıtla benzerliği yine işaretlenir.
     */
    private static void markPossibleDuplicates(List<Event> events, List<SeparateDoses> confirmed) {
        var delivered = events.stream().filter(CareRules::isDelivered)
                .sorted(comparing(CareRules::sourceRank).thenComparing(byTime(Event::receivedAt)).thenComparing(Event::id))
                .toList();
        var position = new IdentityHashMap<Event, Integer>();
        for (var i = 0; i < events.size(); i++) position.put(events.get(i), i);
        var accepted = new Nearby();
        for (var e : delivered) {
            var similar = accepted.around(e).filter(a -> mayBeSameDose(a, e)).toList();
            var separate = similar.stream().filter(a -> isConfirmed(a, e, confirmed)).findFirst();
            var original = similar.stream().filter(a -> !isConfirmed(a, e, confirmed)).findFirst();
            var marked = separate.isPresent() ? e.separateFrom(separate.get().id()) : e;
            if (original.isPresent()) {
                marked = marked.duplicateOf(original.get().id(), canBeSeparate(original.get(), e) ? true : null);
            } else accepted.add(e);
            events.set(position.get(e), marked);
        }
    }

    /** Aylarca kayıtta her doz bütün dozlarla karşılaştırılmasın diye zamana göre dizilir. */
    private static class Nearby {
        private record Entry(int order, Event event) {}

        private final TreeMap<Instant, List<Entry>> byStart = new TreeMap<>();
        private Duration longest = MATCH_WINDOW;
        private int count;

        void add(Event e) {
            byStart.computeIfAbsent(instant(e.effectiveAt()), k -> new ArrayList<>()).add(new Entry(count++, e));
            if (e.endsAt() == null) return;
            var length = Duration.between(instant(e.effectiveAt()), instant(e.endsAt()));
            if (length.compareTo(longest) > 0) longest = length;
        }

        /** Eşleşebilecek kadar yakın kayıtlar, eklenme sırasıyla. */
        Stream<Event> around(Event e) {
            var start = instant(e.effectiveAt());
            var until = start.plus(MATCH_WINDOW);
            if (e.endsAt() != null && instant(e.endsAt()).isAfter(until)) until = instant(e.endsAt());
            return byStart.subMap(start.minus(longest), true, until, true).values().stream().flatMap(List::stream)
                    .sorted(Comparator.comparingInt(Entry::order)).map(Entry::event);
        }
    }

    private static boolean isConfirmed(Event a, Event b, List<SeparateDoses> confirmed) {
        return canBeSeparate(a, b) && confirmed.stream().anyMatch(c -> c.covers(a, b));
    }

    /** İptal edilen kayıt onaylansa da sayılmaz; pompa aynı anda iki bazal dilimi uygulayamaz. */
    private static boolean canBeSeparate(Event original, Event e) {
        return !"cancelled".equals(e.status()) && !(isSegment(original) && isSegment(e));
    }

    /** İptal kaydı toplama girmez ama bildirilen miktarı varsa başka kaynaktaki kopyası da sayılmamalıdır. */
    private static boolean isDelivered(Event e) {
        return "insulin".equals(e.type()) && isFinal(e) && e.deliveredUnits() != null
                && (!"cancelled".equals(e.status()) || hasCancelledAmount(e));
    }

    private static boolean hasCancelledAmount(Event e) {
        return "cancelled".equals(e.status()) && e.deliveredUnits() != null && e.deliveredUnits() > 0;
    }

    /** Pompa olay kimliği taşıyan, sonra pompaya en yakın kaynak asıl kayıt sayılır. */
    private static int sourceRank(Event e) {
        var kind = List.of("pump", "loop").indexOf(e.source().kind());
        return (e.pumpEvent() == null ? 10 : 0) + (kind < 0 ? 2 : kind);
    }

    private static boolean mayBeSameDose(Event a, Event b) {
        if (!a.delivery().equals(b.delivery())) return false;
        if (a.source().name().equals(b.source().name())) return isTypedTwice(a, b);
        // İkisinde de kimlik varsa kesin eşleştirme yukarıda yapılmıştır; kalanlar ayrı dozdur.
        if (a.pumpEvent() != null && b.pumpEvent() != null) return false;
        if (startsTogether(a, b)) return true;
        // Bazal kaynaklarda farklı bölünebilir; aynı anda iki bazal uygulanmayacağı için örtüşme yeterlidir.
        return "basal".equals(a.delivery()) && a.endsAt() != null && b.endsAt() != null
                && instant(a.effectiveAt()).isBefore(instant(b.endsAt())) && instant(b.effectiveAt()).isBefore(instant(a.endsAt()));
    }

    /** Aynı dozu iki kişi elle yazmış olabilir. Cihaz kendi kayıtlarını tekrarlamaz; farklı miktarlar da ayrı dozdur. */
    private static boolean isTypedTwice(Event a, Event b) {
        return "manual".equals(a.source().kind()) && "manual".equals(b.source().kind()) && a.deliveredUnits().equals(b.deliveredUnits()) && startsTogether(a, b);
    }

    private static boolean startsTogether(Event a, Event b) {
        return Duration.between(instant(a.effectiveAt()), instant(b.effectiveAt())).abs().compareTo(MATCH_WINDOW) <= 0;
    }

    private static boolean isFinal(Event e) {
        return "verified".equals(e.verification())
                && List.of("completed", "partial", "cancelled").contains(e.status());
    }

    private static Event merge(List<Event> group) {
        var finals = group.stream().filter(CareRules::isFinal).toList();
        var pool = finals.isEmpty() ? group : finals;
        var base = pool.stream().filter(e -> "pump".equals(e.source().kind())).findFirst().orElse(pool.getLast());
        var others = group.stream().filter(e -> e != base)
                .map(e -> new MergedRecord(e.source(), e.sourceEventId(), e.receivedAt(), e.status(), e.deliveredUnits()))
                .toList();
        var disagree = finals.stream().anyMatch(e -> !e.status().equals(base.status())
                || !Objects.equals(e.deliveredUnits(), base.deliveredUnits()));
        // Kesin kayıtlar çelişirse birini seçmek yerine miktar sayım dışı kalır.
        return disagree ? base.merged("conflict", null, others) : base.merged(base.verification(), base.deliveredUnits(), others);
    }

    /** Bitişi bilinen bazal dilim; gece yarısını aşarsa iki güne de aittir. */
    private static boolean isSegment(Event e) {
        return "insulin".equals(e.type()) && "basal".equals(e.delivery()) && e.endsAt() != null
                && instant(e.endsAt()).isAfter(instant(e.effectiveAt()));
    }

    /** O gün başlayan kayıtlar ve önceki günden o güne sarkan bazal dilimler. */
    public static List<Event> eventsOf(List<Event> events, LocalDate day) {
        var dayStart = day.atStartOfDay().toInstant(TURKEY);
        return events.stream().filter(e -> day(e.effectiveAt()).equals(day)
                || isSegment(e) && day(e.effectiveAt()).isBefore(day) && instant(e.endsAt()).isAfter(dayStart)).toList();
    }

    private static boolean crossesMidnight(Event e) {
        return isSegment(e)
                && instant(e.endsAt()).isAfter(day(e.effectiveAt()).plusDays(1).atStartOfDay().toInstant(TURKEY));
    }

    /** Henüz bitmemiş dilimin ne kadarının verildiği bilinemez. */
    private static boolean isUnfinished(Event e, Instant now) {
        return isSegment(e) && instant(e.endsAt()).isAfter(now);
    }

    /** Erken duran dilimde insülinin hangi güne ait olduğu bilinemez. */
    private static boolean isUnsplittable(Event e) {
        return "partial".equals(e.status()) && crossesMidnight(e);
    }

    /** Olayı istenen günün görünümüne hazırlar. */
    public static Event inDay(Event e, LocalDate day, Instant now) {
        var units = countedUnits(e, day, now);
        return e.inDay(units, day(e.effectiveAt()).isBefore(day) ? true : null,
                units != null && crossesMidnight(e) ? true : null);
    }

    /** Kaydın o günün teslim toplamına girecek miktarı; girmiyorsa null. */
    public static Double countedUnits(Event e, LocalDate day, Instant now) {
        var milli = countedMilli(e, day, now);
        return milli == null ? null : milli / 1000.0;
    }

    /** Kayan nokta hatasını önlemek için binde bir ünite olarak hesaplanır. */
    private static Long countedMilli(Event e, LocalDate day, Instant now) {
        var units = verifiedUnits(e);
        if (units == null || isUnfinished(e, now) || isUnsplittable(e)) return null;
        var milli = Math.round(units * 1000);
        if (!isSegment(e)) return milli;
        // Dilim boyunca hız sabit sayılır. İki kümülatif değerin farkı alındığı için günlerin payları tam miktarı verir.
        var dayStart = day.atStartOfDay().toInstant(TURKEY);
        return deliveredBy(e, milli, dayStart.plus(Duration.ofDays(1))) - deliveredBy(e, milli, dayStart);
    }

    private static long deliveredBy(Event e, long milli, Instant until) {
        var start = instant(e.effectiveAt());
        var length = Duration.between(start, instant(e.endsAt())).toMillis();
        var elapsed = Math.clamp(Duration.between(start, until).toMillis(), 0L, length);
        return (2 * milli * elapsed + length) / (2 * length);
    }

    /**
     * Loop bazalın yalnız hızını bildirir ve beş dakikada bir yenisini yazar. Bunlar bazal boşluğu olarak bildirilir;
     * ayrıca tek tek sayılırsa miktarı bilinmeyen bir bolus yüzlerce kaydın arasında kaybolur.
     */
    private static boolean isRateOnly(Event e) {
        return "loop".equals(e.source().kind()) && "basal".equals(e.delivery()) && e.deliveredUnits() == null && e.rateUnitsPerHour() != null && isFinal(e);
    }

    private static Double verifiedUnits(Event e) {
        if (!"insulin".equals(e.type()) || !"verified".equals(e.verification())) return null;
        if (!"completed".equals(e.status()) && !"partial".equals(e.status())) return null;
        if (e.possibleDuplicateOf() != null) return null;
        return e.deliveredUnits();
    }

    public static Summary summarize(List<Event> dayEvents, LocalDate day, Instant now) {
        return summarize(dayEvents, day, now, false);
    }

    /** O gün veya bir önceki gün uzun etkili doz var mı? Etkisi yaklaşık bir gün, kimi insülinde daha uzun sürer. */
    static boolean hasLongActing(List<Event> events, LocalDate day) {
        return events.stream().filter(e -> LONG_ACTING.equals(e.delivery())).map(e -> day(e.effectiveAt()))
                .anyMatch(d -> d.equals(day) || d.equals(day.minusDays(1)));
    }

    /** longActing: bazalı kalemle alan kişide pompa dilimi olmaması eksik kayıt değildir. */
    static Summary summarize(List<Event> dayEvents, LocalDate day, Instant now, boolean longActing) {
        var dayStart = day.atStartOfDay().toInstant(TURKEY);
        var dayEnd = dayStart.plus(Duration.ofDays(1));
        var milli = new LinkedHashMap<String, Long>();
        var covered = new ArrayList<Instant[]>();
        int pending = 0, unknown = 0, conflict = 0, duplicate = 0, unfinished = 0, unsplit = 0, cancelled = 0, insulin = 0;
        var estimated = false;
        String lastBolusId = null;

        for (var e : dayEvents) {
            if (!"insulin".equals(e.type())) continue;
            insulin++;
            var units = countedMilli(e, day, now);
            var basal = "basal".equals(e.delivery()) && e.endsAt() != null;
            if ("conflict".equals(e.verification())) conflict++;
            else if (e.possibleDuplicateOf() != null) duplicate++;
            else if ("started".equals(e.status())) pending++;
            else if (hasCancelledAmount(e)) cancelled++;
            else if ("completed".equals(e.status()) || "partial".equals(e.status())) {
                if (isRateOnly(e)) continue;
                if (verifiedUnits(e) == null) unknown++;
                else if (isUnfinished(e, now)) unfinished++;
                else if (isUnsplittable(e)) unsplit++;
            }
            if (units == null) continue;
            if (crossesMidnight(e)) estimated = true;
            milli.merge(e.delivery(), units, Long::sum);
            if ("bolus".equals(e.delivery())) lastBolusId = e.id();
            if (basal) covered.add(new Instant[] {instant(e.effectiveAt()), instant(e.endsAt())});
        }

        covered.sort(comparing(c -> c[0]));
        var reach = dayStart;
        var hole = false;
        for (var c : covered) {
            if (c[0].isAfter(reach)) hole = true;
            if (c[1].isAfter(reach)) reach = c[1];
        }
        if (reach.isBefore(now.isBefore(dayEnd) ? now : dayEnd)) hole = true;

        var gaps = new ArrayList<Gap>();
        if (pending > 0) gaps.add(new Gap("PENDING", pending));
        if (unknown > 0) gaps.add(new Gap("UNKNOWN_AMOUNT", unknown));
        if (conflict > 0) gaps.add(new Gap("CONFLICT", conflict));
        if (duplicate > 0) gaps.add(new Gap("POSSIBLE_DUPLICATE", duplicate));
        if (cancelled > 0) gaps.add(new Gap("CANCELLED_AMOUNT", cancelled));
        if (unfinished > 0) gaps.add(new Gap("BASAL_UNFINISHED", unfinished));
        if (unsplit > 0) gaps.add(new Gap("BASAL_UNSPLIT", unsplit));
        if (hole && insulin > 0 && (!longActing || dayEvents.stream().anyMatch(e -> "basal".equals(e.delivery())))) gaps.add(new Gap("BASAL_HOLE", null));

        Double total = milli.isEmpty() ? null : milli.values().stream().mapToLong(Long::longValue).sum() / 1000.0;
        return new Summary(total, units(milli.get("bolus")), units(milli.get("microbolus")), units(milli.get("basal")), units(milli.get(LONG_ACTING)),
                lastBolusId, estimated ? true : null, gaps);
    }

    private static Double units(Long milli) {
        return milli == null ? null : milli / 1000.0;
    }
}
