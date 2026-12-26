import Foundation
import Testing
@testable import BakimCore

private struct Case: Decodable {
    struct Expected: Decodable {
        var per100, portion, loose, weight: Double?
        let measure: FoodUnit
        var doubts: [String]?
    }

    let note: String
    let words: [LabelWord]
    let expected: Expected?
}

extension LabelWord: Decodable {
    public init(from decoder: any Decoder) throws {
        var list = try decoder.unkeyedContainer()
        self.init(try list.decode(String.self), x0: try list.decode(Double.self), y0: try list.decode(Double.self),
                  x1: try list.decode(Double.self), y1: try list.decode(Double.self), h: try list.decode(Double.self))
    }
}

private func draft(_ carbs: String, _ basis: LabelBasis? = nil, _ portion: String = "", _ measure: FoodUnit = .g, name: String = "Bisküvi") -> LabelDraft {
    var draft = LabelDraft()
    (draft.name, draft.carbs, draft.basis, draft.portion, draft.measure) = (name, carbs, basis, portion, measure)
    return draft
}

struct LabelTests {
    @Test func ortakEtiketlerWebdekiGibiOkunur() throws {
        let file = URL(filePath: #filePath).deletingLastPathComponent().appending(path: "../../../../contract/label-cases.json")
        let cases = try JSONDecoder().decode([Case].self, from: Data(contentsOf: file))
        #expect(cases.count > 30)
        for one in cases {
            let read = readLabel(one.words)
            #expect((read == nil) == (one.expected == nil), "\(one.note)")
            guard let read, let expected = one.expected else { continue }
            #expect([read.carbs.per100?.value, read.carbs.portion?.value, read.carbs.loose?.value, read.portion]
                == [expected.per100, expected.portion, expected.loose, expected.weight], "\(one.note)")
            #expect(read.measure == expected.measure, "\(one.note)")
            var draft = LabelDraft()
            draft.fill(read)
            #expect(draft.doubts(read).map(\.rawValue) == expected.doubts ?? [], "\(one.note)")
        }
    }

    @Test func porsiyonDegeri100GramaCevrilir() throws {
        #expect(draft("15", .portion, "25").per100 == 60)
        #expect(try draft("10", .portion, "30", name: " Bisküvi ").food() == OwnFood(name: "Bisküvi", carbsPer100g: 33.33, portion: 30, measure: .g))
        #expect(draft("15", .portion).per100 == nil && draft("15").per100 == nil && draft("621", .per100).per100 == nil)
        #expect(draft("130", .per100, "", .ml).per100 == 130)
    }

    @Test func eksikEtiketNedenEklenemediginiSoyler() {
        func why(_ draft: LabelDraft) -> String {
            do { return "\(try draft.food())" } catch { return (error as? InvalidEntry)?.message ?? "\(error)" }
        }
        #expect(why(draft("10", .per100, name: "")).contains("adını"))
        #expect(why(draft("10")).contains("100 g için mi"))
        #expect(why(draft("10", .portion)).contains("kaç g"))
        #expect(why(draft("621", .per100)).contains("olanaksız"))
    }

    @Test func yanVeyaTersCekilenEtiketinYonuYazidanBulunur() {
        func turns(_ x: Double, _ y: Double) -> Int { quarterTurns([LabelWord("a", x0: 0, y0: 0, x1: x, y1: y, h: 10)]) }
        let found: [Int] = [turns(50, 5), turns(3, 50), turns(-50, 0), turns(0, -50), quarterTurns([])]
        #expect(found == [0, 1, 2, 3, 0])
    }

    @Test func porsiyonuYazmayanIcecekOlculerekEklenir() throws {
        let food = Food(id: "1", OwnFood(name: "İçecek", carbsPer100g: 10, portion: nil, measure: .ml), margin: 0.2, own: true)
        var table = try contractTable(), pick = FoodPick(food)
        table.add(food)
        table.add(Food(id: "2", OwnFood(name: "içecek", carbsPer100g: 11, portion: nil, measure: .ml), margin: 0.2, own: true))
        #expect(table.own.map(\.id) == ["2"])
        #expect(pick.amount == "" && pick.unit == .weighed && pick.unit.label(pick.measure) == "ml, ölçüldü")
        pick.amount = "200"
        #expect(pick.estimate(table)?.carbs == 20)
    }
}
