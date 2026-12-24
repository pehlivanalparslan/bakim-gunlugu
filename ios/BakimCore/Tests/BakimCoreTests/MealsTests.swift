import Foundation
import Testing
@testable import BakimCore

private func contract<T: Decodable>(_ name: String) throws -> T {
    let file = URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../../../../contract/expected/\(name).json").standardized
    return try JSONDecoder().decode(T.self, from: Data(contentsOf: file))
}

@Test func ogunSozlesmesi() throws {
    let outcomes: MealOutcomes = try contract("meals-7")
    let first = try #require(outcomes.meals.first)
    #expect(first.state == "ongoing" && first.riseMgDl == nil && !first.notes.isEmpty)
    // Yükselişi hesaplanamayan öğün sıralamaya girmez.
    #expect(outcomes.highestFirst.first?.name == "Lahmacun ve ayran")
    #expect(outcomes.highestFirst.count == outcomes.meals.filter { $0.riseMgDl != nil }.count)
}

@Test func bolusZamaniMetni() {
    let texts = [(4.5, 10), (1, 0), (3, -12)].map { MealOutcome.Bolus(units: $0.0, minutesBefore: $0.1).text }
    #expect(texts == ["Bolus 4,5 ünite, yemekten 10 dakika önce", "Bolus 1 ünite, yemekle birlikte", "Bolus 3 ünite, yemekten 12 dakika sonra"])
}

@Test func ogunCizgisiBosluktaKesilir() throws {
    let json = #"{"id":"a","at":"2026-12-23T12:00:00+03:00","state":"measured","notes":[],"points":[{"minute":0,"mgDl":100},{"minute":30,"mgDl":110},{"minute":61,"mgDl":120}]}"#
    #expect(try JSONDecoder().decode(MealOutcome.self, from: Data(json.utf8)).runs.map(\.count) == [2, 1])
}

@Test func hatirlatmalarOkunur() throws {
    let view: CareView = try contract("care")
    #expect(view.reminders?.first == Reminder(id: "device-sensor", at: "2026-12-24T19:30:00+03:00", title: "Sensör değişim zamanı",
                                              text: "Değiştirince Bakım bölümüne kaydedin."))
}
