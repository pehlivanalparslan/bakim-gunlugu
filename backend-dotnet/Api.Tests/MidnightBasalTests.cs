using System.Globalization;
using System.Text.Json;
using BakimGunlugu.Api;
using Xunit;

/// <summary>Gece yarısını aşan bazal dilimler; Spring testleri de aynı dosyayı kullanır.</summary>
public class MidnightBasalTests
{
    public record Expected(string Day, double? Basal, Dictionary<string, double?> Counted, List<string> Gaps);

    public record Case(string Name, List<Event> Events, List<Expected> Expected);

    private static readonly List<Case> All = JsonSerializer.Deserialize<List<Case>>(
        File.ReadAllText(Path.Combine(AppContext.BaseDirectory, "midnight-basal-cases.json")), JsonSerializerOptions.Web)!;

    public static TheoryData<string> Names => [.. All.Select(c => c.Name)];

    [Theory]
    [MemberData(nameof(Names))]
    public void SplitsByDay(string name)
    {
        var c = All.Single(x => x.Name == name);
        var events = CareRules.Reconcile(c.Events);
        foreach (var expected in c.Expected)
        {
            var day = DateOnly.Parse(expected.Day, CultureInfo.InvariantCulture);
            var ofDay = CareRules.EventsOf(events, day);
            var summary = CareRules.Summarize(ofDay, day, CareRules.Instant("2026-12-25T00:00:00+03:00"));

            Assert.Equal(expected.Counted, ofDay.ToDictionary(e => e.Id, e => CareRules.CountedUnits(e, day)));
            Assert.Equal(expected.Basal, summary.Basal);
            Assert.Equal(expected.Basal, summary.Total);
            Assert.Equal(expected.Gaps, summary.Gaps.Select(g => g.Code));
        }
    }
}
