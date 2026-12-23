import Foundation
import Testing
@testable import BakimCore

private func times(_ minutes: [Double]) -> [Date] { minutes.map { Date(timeIntervalSince1970: $0 * 60) } }

@Test func komsuOlcumlerBirlesirBoslukKesilir() {
    #expect(chartSegments(times([0, 5, 10, 25, 30, 60])) == [0, 0, 0, 1, 1, 2])
    // Tek eksik ölçüm (10 dakika) çizgiyi kesmez, iki eksik keser.
    #expect(chartSegments(times([0, 5, 15, 20, 35])) == [0, 0, 0, 0, 1])
    #expect(chartSegments([]) == [])
    #expect(chartSegments(times([3])) == [0])
}

@Test func seyrekOlcenSensorunNoktalariDaBirlesir() {
    #expect(chartSegments(times([0, 15, 30, 45, 90, 105])) == [0, 0, 0, 0, 1, 1])
}
