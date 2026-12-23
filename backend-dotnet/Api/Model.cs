namespace BakimGunlugu.Api;

// API sözleşmesindeki tipler (contract/openapi.yaml). Boş alanlar yazılmaz; eksik veri sıfır olmaz.
public record Source(string Kind, string Name);

public record PumpEvent(string PumpId, int Sequence);

public record MergedRecord(Source Source, string SourceEventId, string ReceivedAt, string Status, double? DeliveredUnits);

public record Event
{
    public required string Type { get; init; }
    public required string Id { get; init; }
    public required string SourceEventId { get; init; }
    public required Source Source { get; init; }
    public required string EffectiveAt { get; init; }
    public required string ReceivedAt { get; init; }
    public required string Verification { get; init; }
    public string? Unit { get; init; }
    public int? Value { get; init; }
    public string? Name { get; init; }
    public double? ConsumedCarbsG { get; init; }
    public string? Delivery { get; init; }
    public string? Status { get; init; }
    public double? RequestedUnits { get; init; }
    public double? DeliveredUnits { get; init; }
    public double? CountedUnits { get; init; }
    public double? RateUnitsPerHour { get; init; }
    public string? EndsAt { get; init; }
    public PumpEvent? PumpEvent { get; init; }
    public IReadOnlyList<MergedRecord>? MergedFrom { get; init; }
    public bool? CarriedOver { get; init; }
    public bool? SplitEstimate { get; init; }
}

public record Gap(string Code, int? Count);

public record Summary(double? Total, double? Bolus, double? Microbolus, double? Basal, string? LastBolusId, bool? Estimated, IReadOnlyList<Gap> Gaps);

public record DayView(string Day, string Today, string Now, Summary Summary, IReadOnlyList<Event> Events);
