import Foundation
import Testing
@testable import BakimCore

private let contract = URL(filePath: #filePath).deletingLastPathComponent().appending(path: "../../../../contract")

@Suite struct HelpTests {
    private let numbers = EmergencyNumbers(at: contract.appending(path: "emergency-numbers.json"))

    @Test func listedeOlmayanUlkeyeNumaraUydurulmaz() {
        #expect(numbers.number(for: "TR") == "112")
        #expect(numbers.number(for: "US") == "911")
        #expect(numbers.number(for: "XX") == nil)
        #expect(numbers.countries.first == "TR")
        #expect(numbers.countries.count > 150)
    }

    @Test func dosyaOkunamazsaTurkiyeninNumarasiKalir() {
        #expect(EmergencyNumbers(at: nil).number(for: "TR") == "112")
    }

    @Test func uzaklikYaklasikYazilirKonumYuvarlanir() {
        #expect(formatDistance(20) == "yaklaşık 100 m")
        #expect(formatDistance(840) == "yaklaşık 800 m")
        #expect(formatDistance(1234) == "yaklaşık 1,2 km")
        let here = Position(roundingLatitude: 39.123456, longitude: -32.98765)
        #expect(here.latitude == 39.123 && here.longitude == -32.988)
    }

    @Test func sunucununYanitiOkunurYazmayanBilgiVarsayilmaz() throws {
        let view = try JSONDecoder().decode(PlacesView.self, from: Data(contentsOf: contract.appending(path: "expected/places-hospital.json")))
        #expect(view.test && !view.onDuty)
        #expect(view.places[0].emergencyNote == "Acil servisi olup olmadığı yazmıyor")
        #expect(view.places[2].emergencyNote == "Kaynakta acil servisi yok yazıyor")
        #expect(view.places[0].directions.absoluteString.contains("daddr=39.008,33.0"))
    }

    @Test func telefonVeHaritaBaglantilari() {
        #expect(telephone("+90 312 000 00 00")?.absoluteString == "tel:+903120000000")
        #expect(telephone("yok") == nil)
        #expect(PlaceKind.pharmacy.mapSearch(in: "TR").absoluteString == "https://maps.apple.com/?q=n%C3%B6bet%C3%A7i%20eczane")
        #expect(PlaceKind.hospital.mapSearch(in: "DE").absoluteString == "https://maps.apple.com/?q=hospital")
    }
}
