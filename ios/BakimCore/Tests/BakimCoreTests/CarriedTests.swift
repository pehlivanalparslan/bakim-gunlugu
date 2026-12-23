import Foundation
import Testing
@testable import BakimCore

@Test func carriedSegmentShowsDateAndEstimate() throws {
    let json = """
    {"day":"2026-12-22","today":"2026-12-23","now":"2026-12-23T14:00:00+03:00","summary":{"gaps":[],"estimated":true},
     "events":[{"type":"insulin","id":"a","sourceEventId":"a","source":{"kind":"pump","name":"P"},
     "effectiveAt":"2026-12-21T23:00:00+03:00","receivedAt":"2026-12-22T00:30:00+03:00","verification":"verified",
     "delivery":"basal","status":"completed","countedUnits":0.233,"carriedOver":true,"splitEstimate":true}]}
    """
    let view = try parseDay(Data(json.utf8))
    let row = toItems(view.events, .all)[0].row
    #expect(view.summary.estimated == true)
    #expect(row.time == "21 Aralık 23:00")
    #expect(row.value == "0,233 ünite bu güne düşen tahmini pay")
}
