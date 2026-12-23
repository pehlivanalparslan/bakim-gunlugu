using System.Globalization;
using System.Text.Json;
using System.Text.Json.Serialization;
using BakimGunlugu.Api;

// Örnek verinin "şimdi" saati; sunucu saati kullanılmaz.
const string Now = "2026-12-23T14:00:00+03:00";

var builder = WebApplication.CreateBuilder(args);
// Kimlik doğrulama olmadığı için varsayılan olarak yalnız bu bilgisayardan erişilir.
if (string.IsNullOrEmpty(builder.Configuration["urls"])) builder.WebHost.UseUrls("http://127.0.0.1:8080");
builder.Services.ConfigureHttpJsonOptions(o => o.SerializerOptions.DefaultIgnoreCondition = JsonIgnoreCondition.WhenWritingNull);
var app = builder.Build();

var sample = File.ReadAllText(Path.Combine(AppContext.BaseDirectory, "sample-events.json"));
var events = CareRules.Reconcile(JsonSerializer.Deserialize<List<Event>>(sample, JsonSerializerOptions.Web)!);

app.MapGet("/api/v1/days/{day}", (string day) =>
{
    var today = CareRules.Day(Now);
    var date = today;
    if (day != "today" && !DateOnly.TryParseExact(day, "yyyy-MM-dd", CultureInfo.InvariantCulture, DateTimeStyles.None, out date))
        return Results.Problem("Gün YYYY-MM-DD biçiminde olmalı", statusCode: StatusCodes.Status400BadRequest);
    var ofDay = events.Where(e => CareRules.Day(e.EffectiveAt) == date).ToList();
    var summary = CareRules.Summarize(ofDay, date, CareRules.Instant(Now));
    var view = ofDay.Select(e => e with { CountedUnits = CareRules.CountedUnits(e) }).ToList();
    return Results.Ok(new DayView(date.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture),
        today.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture), Now, summary, view));
});

app.Run();

public partial class Program;
