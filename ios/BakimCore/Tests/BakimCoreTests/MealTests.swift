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
        #expect(table.search("corba mercimek").first?.id == "mercimek-corbasi")
        #expect(table.search("nar").prefix(2).allSatisfy { $0.name.hasPrefix("Nar") })
        #expect(table.search("ekmek").contains { $0.id == "cavdar-ekmek" } && table.search("börek").contains { $0.id == "sigara-boregi" })
    }

    @Test func butunYiyeceklerBasliklardanBulunur() throws {
        #expect(table.groups.count == Set(table.foods.map(\.group)).count && table.groups.first == "Ekmek ve hamur işi")
        let bread = try #require(table.foods.first)
        #expect(bread.hint == "1 dilim (25 g): 13 g karbonhidrat")
    }

    @Test func sikYenenOgunlerinYiyecekleriOneCikar() {
        func meal(_ name: String) -> FrequentMeal { FrequentMeal(name: name, carbsG: nil, times: 2) }
        // Adında virgül olan yiyecek de tanınır, başka yiyeceğin adının parçası sayılmaz.
        #expect(table.eaten(in: [meal("Makarna, sade, Yoğurt"), meal("yoğurt, Elma, Tavuk"), meal("Kahvaltı")]).map(\.id) == ["makarna", "yogurt", "elma"])
        let staples = table.staples(besides: table.eaten(in: [meal("Elma")])).map(\.id)
        #expect(staples.count == 9 && staples.first == "ekmek" && !staples.contains("elma"))
    }

    @Test func ayniYiyecekYenidenEklenince() throws {
        var meal = MealEstimate(table: table, picks: [rice])
        meal.picks = meal.putting(try pick("ekmek"))
        meal.picks = meal.putting(try pick("ekmek", "1,5"))
        #expect(meal.picks.map(\.summary) == ["200 g", "2,5 dilim (62,5 g)"])
        // Listeden eklenen pilav fotoğrafın uydurma sonucuna karışmaz.
        meal.picks = meal.putting(try pick("pilav"))
        #expect(meal.picks.count == 3)
        // Düzeltilen satır yerinde kalır.
        var bread = meal.picks[1]
        bread.change(to: .weighed)
        #expect(bread.summary == "Miktar yazılmadı")
        bread.amount = "40"
        meal.picks = meal.putting(bread)
        #expect(meal.picks.count == 3 && meal.picks[1].summary == "40 g")
    }

    @Test func miktarDugmeleriSifiraInmez() throws {
        let half = try #require(try pick("ekmek").stepped(up: false))
        #expect(half.amount == "0,5" && half.stepped(up: false) == nil && half.stepped(up: true)?.amount == "1")
        #expect(rice.stepped(up: true)?.amount == "210")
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
        // Seçim düzeltilince tahminin yazdığı ad da değişir, kişinin yazdığı ad kalır.
        #expect(draft.picks == real.picks && draft.mealName == "Elma")
        let more = MealEstimate(table: table, picks: [try pick("elma"), try pick("muz"), try pick("elma")])
        draft.fill(more, try #require(more.total))
        #expect(draft.mealName == "Elma, Muz")
        draft.fill(FrequentMeal(name: "Kahvaltı", carbsG: 40, times: 3))
        #expect(draft.picks.isEmpty)
    }
}
