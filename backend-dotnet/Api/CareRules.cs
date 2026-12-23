using System.Globalization;

namespace BakimGunlugu.Api;

/// <summary>Tekilleştirme ve teslim toplamı kuralları. Spring arka ucundaki CareRules.java ile aynıdır.</summary>
public static class CareRules
{
    /// <summary>Gün sınırları Türkiye saatine (sabit UTC+3) göredir.</summary>
    private static readonly TimeSpan Turkey = TimeSpan.FromHours(3);
    private static readonly TimeSpan MatchWindow = TimeSpan.FromMinutes(2);

    public static DateTimeOffset Instant(string iso) => DateTimeOffset.Parse(iso, CultureInfo.InvariantCulture);

    public static DateOnly Day(string iso) => DateOnly.FromDateTime(Instant(iso).ToOffset(Turkey).DateTime);

    public static List<Event> Reconcile(IEnumerable<Event> events)
    {
        // Aynı kaynak ve olay kimliğiyle gelenlerden en son ulaşan geçerlidir.
        var latest = new Dictionary<(string, string), Event>();
        foreach (var e in events)
        {
            var key = (e.Source.Name, e.SourceEventId);
            if (!latest.TryGetValue(key, out var old) || Instant(e.ReceivedAt) >= Instant(old.ReceivedAt)) latest[key] = e;
        }

        var result = new List<Event>();
        var groups = new List<List<Event>>();
        foreach (var e in latest.Values)
        {
            if (e.Type != "insulin" || e.PumpEvent is null)
            {
                result.Add(e);
                continue;
            }
            var match = groups.FirstOrDefault(g => Matches(g[0], e));
            if (match is null) groups.Add([e]);
            else match.Add(e);
        }
        result.AddRange(groups.Select(g => g.Count == 1 ? g[0] : Merge(g)));
        return [.. result.OrderBy(e => Instant(e.EffectiveAt)).ThenBy(e => e.Id, StringComparer.Ordinal)];
    }

    private static bool Matches(Event a, Event b) =>
        a.PumpEvent == b.PumpEvent && a.Delivery == b.Delivery
        && (Instant(a.EffectiveAt) - Instant(b.EffectiveAt)).Duration() <= MatchWindow;

    private static bool IsFinal(Event e) =>
        e.Verification == "verified" && e.Status is "completed" or "partial" or "cancelled";

    private static Event Merge(List<Event> group)
    {
        var finals = group.Where(IsFinal).ToList();
        var pool = finals.Count > 0 ? finals : group;
        var chosen = pool.FirstOrDefault(e => e.Source.Kind == "pump") ?? pool[^1];
        var others = group.Where(e => !ReferenceEquals(e, chosen))
            .Select(e => new MergedRecord(e.Source, e.SourceEventId, e.ReceivedAt, e.Status!, e.DeliveredUnits))
            .ToList();
        var disagree = finals.Any(e => e.Status != chosen.Status || e.DeliveredUnits != chosen.DeliveredUnits);
        // Kesin kayıtlar çelişirse birini seçmek yerine miktar sayım dışı kalır.
        return disagree
            ? chosen with { Verification = "conflict", DeliveredUnits = null, MergedFrom = others }
            : chosen with { MergedFrom = others };
    }

    /// <summary>Bitişi bilinen bazal dilim; gece yarısını aşarsa iki güne de aittir.</summary>
    private static bool IsSegment(Event e) =>
        e is { Type: "insulin", Delivery: "basal", EndsAt: not null } && Instant(e.EndsAt) > Instant(e.EffectiveAt);

    private static DateTimeOffset StartOf(DateOnly day) => new(day.ToDateTime(TimeOnly.MinValue), Turkey);

    /// <summary>O gün başlayan kayıtlar ve önceki günden o güne sarkan bazal dilimler.</summary>
    public static List<Event> EventsOf(IEnumerable<Event> events, DateOnly day) =>
        [.. events.Where(e => Day(e.EffectiveAt) == day
            || (IsSegment(e) && Day(e.EffectiveAt) < day && Instant(e.EndsAt!) > StartOf(day)))];

    /// <summary>Kaydın o günün teslim toplamına girecek miktarı; girmiyorsa null.</summary>
    public static double? CountedUnits(Event e, DateOnly day) => CountedMilli(e, day) / 1000.0;

    /// <summary>Kayan nokta hatasını önlemek için binde bir ünite olarak hesaplanır.</summary>
    private static long? CountedMilli(Event e, DateOnly day)
    {
        if (VerifiedUnits(e) is not { } units) return null;
        var milli = (long)Math.Round(units * 1000);
        if (!IsSegment(e)) return milli;
        // Dilim boyunca hız sabit sayılır. İki kümülatif değerin farkı alındığı için günlerin payları tam miktarı verir.
        var dayStart = StartOf(day);
        return DeliveredBy(e, milli, dayStart.AddDays(1)) - DeliveredBy(e, milli, dayStart);
    }

    private static long DeliveredBy(Event e, long milli, DateTimeOffset until)
    {
        var start = Instant(e.EffectiveAt);
        var length = (long)(Instant(e.EndsAt!) - start).TotalMilliseconds;
        var elapsed = Math.Clamp((long)(until - start).TotalMilliseconds, 0L, length);
        return (2 * milli * elapsed + length) / (2 * length);
    }

    private static double? VerifiedUnits(Event e) =>
        e is { Type: "insulin", Verification: "verified", Status: "completed" or "partial" } ? e.DeliveredUnits : null;

    public static Summary Summarize(IEnumerable<Event> dayEvents, DateOnly day, DateTimeOffset now)
    {
        var dayStart = StartOf(day);
        var dayEnd = dayStart.AddDays(1);
        var milli = new Dictionary<string, long>();
        var covered = new List<(DateTimeOffset From, DateTimeOffset To)>();
        int pending = 0, unknown = 0, conflict = 0, insulin = 0;
        string? lastBolusId = null;

        foreach (var e in dayEvents.Where(e => e.Type == "insulin"))
        {
            insulin++;
            var units = CountedMilli(e, day);
            var basal = e.Delivery == "basal" && e.EndsAt is not null;
            if (e.Verification == "conflict") conflict++;
            else if (e.Status == "started") pending++;
            else if (e.Status is "completed" or "partial" && units is null) unknown++;
            if (units is null) continue;
            milli[e.Delivery!] = milli.GetValueOrDefault(e.Delivery!) + units.Value;
            if (e.Delivery == "bolus") lastBolusId = e.Id;
            if (basal) covered.Add((Instant(e.EffectiveAt), Instant(e.EndsAt!)));
        }

        var reach = dayStart;
        var hole = false;
        foreach (var (from, to) in covered.OrderBy(c => c.From))
        {
            if (from > reach) hole = true;
            if (to > reach) reach = to;
        }
        if (reach < (now < dayEnd ? now : dayEnd)) hole = true;

        var gaps = new List<Gap>();
        if (pending > 0) gaps.Add(new("PENDING", pending));
        if (unknown > 0) gaps.Add(new("UNKNOWN_AMOUNT", unknown));
        if (conflict > 0) gaps.Add(new("CONFLICT", conflict));
        if (hole && insulin > 0) gaps.Add(new("BASAL_HOLE", null));

        double? Units(string key) => milli.TryGetValue(key, out var v) ? v / 1000.0 : null;
        double? total = milli.Count == 0 ? null : milli.Values.Sum() / 1000.0;
        return new(total, Units("bolus"), Units("microbolus"), Units("basal"), lastBolusId, gaps);
    }
}
