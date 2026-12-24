import Foundation
import Testing
@testable import BakimCore

func contractTable() throws -> FoodTable {
    let file = URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../../../../contract/foods.json").standardized
    return FoodTable(photo: .test, weighedMargin: 0.15, photoMargin: 0.35, foods: try JSONDecoder().decode([Food].self, from: Data(contentsOf: file)))
}

let ricePhoto = PhotoItem(food: "pilav", name: "Pirinç pilavı", grams: 200, carbsPer100g: 28, margin: 0.3)

struct MealTests {
    private let table: FoodTable
    private let rice: FoodPick

    init() throws {
        table = try contractTable()
        rice = FoodPick(ricePhoto, table, test: true)
    }

    private func pick(_ id: String, _ amount: String = "1") throws -> FoodPick {
        var pick = FoodPick(try #require(table.foods.first { $0.id == id }))
        pick.amount = amount
        return pick
    }

    @Test func aralikMiktarinNasilBelirlendigineBaglidir() throws {
        var weighed = rice, wrong = rice
        weighed.change(to: .weighed)
        wrong.amount = "çok"
        #expect(CarbEstimate([rice], table)?.range == "36–76")
        #expect(CarbEstimate([weighed], table)?.range == "48–64")
        let breakfast = [try pick("ekmek", "2"), try pick("elma")]
        #expect(CarbEstimate(breakfast, table)?.range == "35–56")
        #expect(CarbEstimate(breakfast + [wrong], table) == nil)
        #expect(CarbEstimate([], table) == nil)
    }

    @Test func birimDegisinceYanlisMiktarKalmaz() {
        var pick = rice
        pick.change(to: .weighed)
        #expect(pick.amount == "200")
        pick.change(to: .portion(rice.portions[1]))
        #expect(pick.amount == "1")
        pick.change(to: .weighed)
        #expect(pick.amount == "" && pick.test)
    }

    @Test func aramaTurkceHarfYazilmadanDaBulur() {
        #expect(table.search("PIRINC").first?.id == "pilav")
        #expect(table.search("ıspanak").first?.id == "ispanak")
        #expect(table.search("elma").first?.id == "elma")
        #expect(table.search(" ").isEmpty)
    }

    @Test func formaYazarYazilmisOgunAdiniDegistirmez() throws {
        var draft = EntryDraft(day: "2026-12-23", now: date("2026-12-23T11:00:00Z")), named = draft
        named.mealName = "Öğle"
        let test = MealEstimate(table: table, picks: [rice]), total = try #require(test.total)
        draft.fill(test, total)
        named.fill(test, total)
        #expect(draft.carbs == "56" && draft.mealName == "Pirinç pilavı" && named.mealName == "Öğle")
        // Uydurma sonucun uyarısı sayı değişse de kalır; gerçek tahminin aralığı kalkar.
        draft.write(carbs: "50")
        #expect(draft.testEstimate && draft.estimate != nil)
        let real = MealEstimate(table: table, picks: [try pick("elma")])
        draft.fill(real, try #require(real.total))
        draft.write(carbs: draft.carbs)
        #expect(draft.estimate != nil && !draft.testEstimate)
        draft.write(carbs: "25")
        #expect(draft.estimate == nil)
    }
}
