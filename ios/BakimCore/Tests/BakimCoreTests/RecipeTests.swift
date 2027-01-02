import Foundation
import Testing
@testable import BakimCore

private func contractRecipes() throws -> [Recipe] {
    let file = URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../../../../contract/expected/recipes.json").standardized
    return try JSONDecoder().decode([Recipe].self, from: Data(contentsOf: file))
}

private func recipe(_ id: String) throws -> Recipe { try #require(try contractRecipes().first { $0.id == id }) }

private struct FakeDiary: Diary {
    func signIn(name: String?, password: String) async throws {}
    func signOut() async {}
    func day(_ day: String) async throws -> DayView {
        try parseDay(Data(#"{"day":"2026-12-23","today":"2026-12-23","now":"2026-12-23T18:30:00+03:00","summary":{"gaps":[]},"events":[]}"#.utf8))
    }
    func foods() async throws -> FoodTable { try contractTable() }
    func saveEntry(id: String, _ entry: Entry) async throws {}
    func deleteEntry(id: String) async throws {}
    func setSeparate(id: String, otherId: String, separate: Bool) async throws {}
    func recipes() async throws -> [Recipe] { try contractRecipes() }
}

private struct NoLogin: DiaryStore {
    func load() -> DiaryLogin? { nil }
    func save(_ login: DiaryLogin) throws {}
    func delete() throws {}
}

@Test func aPortionsCarbohydrateDoesNotChangeWithThePortions() throws {
    let apple = try recipe("fistik-ezmeli-elma")
    #expect(apple.carbs.amount == "17")
    let first = apple.ingredients[0], whole = apple.carbs(first, servings: apple.servings)
    #expect(whole == "\(Int(first.carbs.rounded())) g karbonhidrat")
    #expect(apple.amount(first, servings: apple.servings * 2).hasSuffix("\(Int(first.grams * 2)) g"))
}

@Test(arguments: [(0.05, "¼"), (0.5, "½"), (1, "1"), (1.5, "1½"), (2.74, "2¾"), (12.4, "12")])
func householdMeasuresAreRoundedToQuarters(value: Double, text: String) { #expect(quarters(value) == text) }

@Test func filtersKeepWhatTheySay() throws {
    let all = try contractRecipes()
    for meal in Recipe.Meal.allCases {
        #expect(all.of(meal, .lowCarb).allSatisfy { (Int($0.carbs.amount) ?? 99) <= 20 })
        #expect(all.of(meal, .quick).allSatisfy { $0.minutes <= 30 })
        #expect(all.of(meal, .noGluten).allSatisfy { $0.allergens?.contains("Gluten") != true })
    }
    #expect(Recipe.Meal.allCases.flatMap { all.of($0, nil) }.count == all.count)
}

@Test(arguments: [("07:00", Recipe.Meal.breakfast), ("12:00", .lunch), ("16:00", .snack), ("18:30", .dinner), ("23:00", .snack)])
func theSuggestionFollowsTheHourInTurkey(time: String, meal: Recipe.Meal) throws {
    let now = try #require(ISO8601DateFormatter().date(from: "2026-12-23T\(time):00+03:00"))
    #expect(try contractRecipes().suggestion(at: now)?.meal == meal)
}

@Test func aRecipeIsAddedByThePortionOnly() throws {
    let recipe = try recipe("fistik-ezmeli-elma"), pick = FoodPick(recipe)
    #expect(!pick.units.contains(.weighed))
    let estimate = try #require(pick.estimate(try contractTable()))
    #expect(estimate.amount == recipe.carbs.amount && estimate.range == recipe.carbs.range)
    // Pişen yemeğin ağırlığı bilinmez, gram yazılmaz.
    #expect(!pick.summary.contains("100"))
}

@MainActor @Test func aChosenRecipeOpensTheMealAndAsksTheAmount() async throws {
    let day = DayModel(store: NoLogin(), sample: FakeDiary())
    day.load("today")
    await day.task?.value
    let model = RecipeModel(day: day)
    model.open()
    await model.load()
    let chosen = try #require(model.recipes?.first)
    model.choose(chosen)
    #expect(!model.opened)
    #expect(day.draft == nil)
    await model.closed()
    #expect(day.draft?.type == .meal)
    // Kişi miktarı onaylamadan öğüne bir şey yazılmaz.
    #expect(day.meal?.picks.isEmpty == true)
    #expect(day.takeAsked()?.name == chosen.name)
    #expect(day.takeAsked() == nil)
    // Vazgeçilirse sonraki kapanışta yeniden açılmaz.
    day.closeDraft()
    await model.closed()
    #expect(day.draft == nil)
}
