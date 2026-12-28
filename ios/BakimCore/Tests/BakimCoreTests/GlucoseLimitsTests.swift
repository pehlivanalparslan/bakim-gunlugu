import Foundation
import Testing
@testable import BakimCore

private let own = GlucoseLimits(Target(lowMgDl: 80, highMgDl: 140, goalPercent: 70))

@Test func duzeyKisininAraligindanCikar() {
    #expect([69, 70, 79, 80, 140, 141, 400].map { own.level($0) } == [.urgent, .low, .low, .inRange, .inRange, .high, .high])
    #expect([69, 70, 180, 181].map { GlucoseLimits.general.level($0) } == [.urgent, .inRange, .inRange, .high])
    // Alt sınır 60 olsa da 70 altı vurgulu kalır.
    let low = GlucoseLimits(Target(lowMgDl: 60, highMgDl: 180, goalPercent: 70))
    #expect([59, 60, 69, 70].map { low.level($0) } == [.urgent, .urgent, .urgent, .inRange])
}

@Test func hangiAraliginKullanildigiYazar() {
    #expect(own.note == "80–140 mg/dL, belirlediğiniz hedef aralıktır.")
    #expect(GlucoseLimits(nil).note == "70–180 mg/dL genel aralıktır, kişisel hedef değildir.")
    #expect(own.levels == [.high, .low, .urgent])
    #expect(GlucoseLimits.general.levels == [.high, .urgent])
    #expect(GlucoseLimits.general.levels.allSatisfy { $0.text != nil })
}

@Test func egriSinirlardaBolunur() {
    let points = [CurvePoint(x: 0, value: 120), CurvePoint(x: 1, value: 160), CurvePoint(x: 2, value: 60), CurvePoint(x: 3, value: 50, segment: 1)]
    let pieces = levelPieces(points, own)
    #expect(pieces.map(\.level) == [.inRange, .high, .inRange, .low, .urgent])
    #expect(pieces[1].points.map(\.value) == [140, 160, 140])
    #expect(pieces[1].points.map(\.x) == [0.5, 1, 1.2])
    // Komşu parçalar aynı noktada buluşur; boşluğun ötesine geçilmez.
    for (a, b) in zip(pieces, pieces.dropFirst()) { #expect(a.points.last == b.points.first) }
    #expect(pieces.last?.points.last == points[2])
    #expect(levelPieces([points[0]], own).isEmpty)
}

@Test func gunYanitindakiHedefOkunur() throws {
    func view(_ extra: String) throws -> DayView {
        try parseDay(Data(#"{"day":"2026-12-23","today":"2026-12-23","now":"2026-12-23T10:00:00Z","summary":{"gaps":[]},"events":[]\#(extra)}"#.utf8))
    }
    #expect(try GlucoseLimits(view("").target) == .general)
    #expect(try GlucoseLimits(view(#","target":{"lowMgDl":80,"highMgDl":140,"goalPercent":70}"#).target) == own)
}
