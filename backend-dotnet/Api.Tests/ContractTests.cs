using System.Net;
using System.Text.Json.Nodes;
using Microsoft.AspNetCore.Mvc.Testing;
using Xunit;

public class ContractTests(WebApplicationFactory<Program> factory) : IClassFixture<WebApplicationFactory<Program>>
{
    [Theory]
    [InlineData("2026-12-20")]
    [InlineData("2026-12-21")]
    [InlineData("2026-12-22")]
    [InlineData("2026-12-23")]
    public async Task MatchesExpected(string day)
    {
        var expected = JsonNode.Parse(File.ReadAllText(Path.Combine(AppContext.BaseDirectory, "expected", $"day-{day}.json")));
        var actual = JsonNode.Parse(await factory.CreateClient().GetStringAsync($"/api/v1/days/{day}"));
        Assert.True(JsonNode.DeepEquals(expected, actual), $"Fark: {actual}");
    }

    [Theory]
    [InlineData("dun")]
    [InlineData("2026-13-01")]
    public async Task RejectsBadDay(string day)
    {
        var response = await factory.CreateClient().GetAsync($"/api/v1/days/{day}");
        Assert.Equal(HttpStatusCode.BadRequest, response.StatusCode);
    }
}
