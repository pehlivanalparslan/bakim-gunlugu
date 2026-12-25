import Foundation
import Testing
@testable import BakimCore

private let now = date("2026-12-23T21:30:00Z")

private func invalid(_ draft: EntryDraft) -> String? {
    do { _ = try draft.entry(now: now) } catch { return (error as? InvalidEntry)?.message }
    return nil
}

@Test func gunTurkiyeSaatineGoredirGecmisGununSaatiTahminEdilmez() {
    #expect(EntryDraft(day: "2026-12-24", now: now).time == "00:30")
    var past = EntryDraft(day: "2026-12-23", now: now)
    past.mealName = "Elma"
    #expect(past.time == nil)
    #expect(invalid(past) == "Saati seçin.")
}

@Test func yazilanlarKaydaCevrilir() throws {
    var draft = EntryDraft(day: "2026-12-24", now: now)
    #expect(invalid(draft) == "Ne yendiğini yazın.")
    draft.mealName = " Elma "
    let at = "2026-12-24T00:30:00+03:00"
    #expect(try draft.entry(now: now) == Entry(type: "meal", effectiveAt: at, mealName: "Elma"))
    draft.carbs = "12,5"
    let entry = try draft.entry(now: now)
    let json = try JSONSerialization.jsonObject(with: JSONEncoder().encode(entry)) as? [String: Any]
    // Boş alan gönderilmez.
    #expect(json?.keys.sorted() == ["carbsG", "effectiveAt", "mealName", "type"])
    #expect(String(decoding: try JSONEncoder().encode(entry), as: UTF8.self).contains("\"carbsG\":12.5"))
    draft.time = "00:31"
    #expect(invalid(draft) == "Kayıt zamanı 00:30 saatinden sonra olamaz.")

    // Başka türün alanına yazılan gönderilmez.
    draft.time = "00:30"
    draft.type = .insulin
    draft.units = "2,35"
    #expect(try draft.entry(now: now) == Entry(type: "insulin", effectiveAt: at, units: Decimal(string: "2.35")))
    #expect(String(decoding: try JSONEncoder().encode(draft.entry(now: now)), as: UTF8.self).contains("\"units\":2.35"))
    for text in ["", "iki", "-1", "1,2,3", "1e3", "2,", "٣", String(repeating: "9", count: 200)] {
        draft.units = text
        #expect(invalid(draft) == "Dozu sayı olarak yazın, örneğin 2,5.", "\(text)")
    }
}

@Test func kayitDuzeltmeFormunaOlduguGibiGelir() throws {
    let draft = EntryDraft(try event(#""type":"insulin","deliveredUnits":2.5,"effectiveAt":"2026-12-23T21:15:00Z""#))
    #expect(draft.editing && draft.id == "a" && draft.type == .insulin)
    #expect([draft.date, draft.time, draft.units, draft.carbs] == ["2026-12-24", "00:15", "2,5", ""])
}

@Test func uzunEtkiliDozTuruyleGiderVeCizimeGirmez() throws {
    let record = try event(#""type":"insulin","delivery":"longActing","status":"completed","deliveredUnits":14,"countedUnits":14,"effectiveAt":"2026-12-23T21:15:00Z""#)
    var draft = EntryDraft(record)
    #expect(draft.isLongActing)
    #expect(try draft.entry(now: date("2026-12-24T00:30:00+03:00")).delivery == "longActing")
    draft.isLongActing = false
    #expect(try draft.entry(now: date("2026-12-24T00:30:00+03:00")).delivery == nil)
    #expect(!inDoseLane(record))
    #expect(Item(id: "a", events: [record]).row.title == "Uzun etkili insülin")
    #expect(TaskKind.main.count == 4 && TaskKind.longInsulin.isInsulin)
}

/// Kimliği "a" olan, elle girilmiş kayıt.
func event(_ fields: String) throws -> CareEvent {
    try JSONDecoder().decode(CareEvent.self, from: Data("""
        {"id":"a","sourceEventId":"a","source":{"kind":"manual","name":"Elle giriş"},"receivedAt":"2026-12-23T21:15:00Z",
         "verification":"verified","editable":true,\(fields)}
        """.utf8))
}

@Test func saatBeserDakikaKayar() {
    let shift = { (time: String, minutes: Int) in shiftTime("2026-12-24", time, minutes: minutes, now: now).map { "\($0.day) \($0.time)" } }
    #expect(shift("00:03", -5) == "2026-12-23 23:58")
    #expect(shift("00:25", 5) == "2026-12-24 00:30")
    #expect(shift("00:26", 5) == nil)
}

private func expected(_ name: String) throws -> Data {
    try Data(contentsOf: URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../../../../contract/expected/\(name).json").standardized)
}

@Test func sikYenenOgunAdiVeSonMiktariDoldurur() throws {
    let meals = try JSONDecoder().decode([FrequentMeal].self, from: expected("frequent-meals"))
    var draft = EntryDraft(day: "2026-12-24", now: now)
    draft.fill(meals[0])
    #expect([draft.mealName, draft.carbs] == ["Okul yemeği: makarna ve yoğurt", "55"])
    // Bilinmeyen miktar sıfır olmaz, öncekinin miktarı da kalmaz.
    let simit = FrequentMeal(name: "Simit", carbsG: nil, times: 2)
    draft.fill(simit)
    #expect(try draft.entry(now: now).carbsG == nil)
    #expect(simit.label == "Simit, miktar yok" && meals[0].label == "Okul yemeği: makarna ve yoğurt, 55 g")
}

@Test func gununOzetiBilinmeyenMiktariEnAzDiyeYazar() throws {
    let day = try #require(try parseDay(expected("day-2026-12-23")).overview)
    #expect(day.carbs == "en az 105" && day.readings == 157)
}
