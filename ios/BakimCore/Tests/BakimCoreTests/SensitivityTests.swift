import Foundation
import Testing
@testable import BakimCore

@Test func sensitivityKeepsMissingRangeEmpty() throws {
    let json = """
    {"days":84,"from":"2026-10-01","to":"2026-12-23","now":"2026-12-23T20:00:00+03:00","records":8,
     "hours":[{"title":"17:00–24:00","records":8,"lows":0,"lowMgDl":39,"highMgDl":41,"currentMgDl":60,"text":"8 düzeltmeden."},
              {"title":"06:00–11:00","records":1,"lows":0,"text":"1 uygun düzeltme var"}],
     "periods":[],"links":[{"title":"Egzersiz","text":"Karşılaştırılmadı","groups":[]}],"skipped":[{"text":"Neden","count":2}],"notes":["Not"]}
    """
    let result = try JSONDecoder().decode(Sensitivity.self, from: Data(json.utf8))
    #expect(result.hours[0].rangeText == "39–41 mg/dL")
    #expect(result.hours[1].range == nil && result.hours[1].rangeText == nil)
    #expect(abs(result.scale - 63) < 0.001)
    #expect(result.blocked == nil && result.skipped[0].count == 2)
}
