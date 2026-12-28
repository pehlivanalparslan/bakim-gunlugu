import Foundation

/// Acil numaralar uygulamanın içindedir: internet, giriş veya konum izni olmadan görünür.
public struct EmergencyNumbers: Sendable {
    public static let fallback = "112"
    public static let shared = EmergencyNumbers(at: Bundle.main.url(forResource: "emergency-numbers", withExtension: "json"))

    private let known: [String: String]

    /// Dosya okunamazsa yalnız Türkiye'nin numarası bilinir.
    init(at url: URL?) {
        known = url.flatMap { try? Data(contentsOf: $0) }.flatMap { try? JSONDecoder().decode([String: String].self, from: $0) } ?? ["TR": "112"]
    }

    /// Listede olmayan ülkenin numarası uydurulmaz.
    public func number(for country: String) -> String? { known[country] }

    /// Türkiye başta, gerisi seçilen dilin alfabesiyle.
    public var countries: [String] {
        let names = known.keys.map { (code: $0, name: countryName($0)) }
        return names.sorted {
            if ($0.code == "TR") != ($1.code == "TR") { return $0.code == "TR" }
            return $0.name.compare($1.name, locale: Language.locale) == .orderedAscending
        }.map(\.code)
    }
}

public func countryName(_ code: String) -> String { Language.locale.localizedString(forRegionCode: code) ?? code }

public enum PlaceKind: String, CaseIterable, Sendable, Encodable {
    case hospital, pharmacy

    public var title: String { self == .hospital ? tr("En yakın hastane") : tr("En yakın eczane") }
    public var unnamed: String { self == .hospital ? tr("Adı yazılmamış hastane") : tr("Adı yazılmamış eczane") }

    /// Apple Haritalar'da konumun çevresinde arar. Türkiye dışında İngilizce sözcük daha çok yerde sonuç verir.
    public func mapSearch(in country: String) -> URL {
        let words = country != "TR" ? rawValue : self == .hospital ? "acil servis hastane" : "nöbetçi eczane"
        return URL(string: "https://maps.apple.com/")!.appending(queryItems: [URLQueryItem(name: "q", value: words)])
    }
}

/// Yaklaşık 100 metreye yuvarlanır; daha kesin konum telefondan çıkmaz.
public struct Position: Equatable, Sendable {
    public let latitude, longitude: Double

    public init(roundingLatitude latitude: Double, longitude: Double) {
        self.latitude = (latitude * 1000).rounded() / 1000
        self.longitude = (longitude * 1000).rounded() / 1000
    }
}

struct PlacesQuestion: Encodable {
    let kind: PlaceKind
    let latitude, longitude: Double
}

/// Kaynakta yazmayan alan nil'dir; `emergency` nil ise acil servisi olup olmadığı bilinmez.
public struct Place: Decodable, Equatable, Sendable, Identifiable {
    public let name, phone, address: String?
    public let emergency: Bool?
    public let hours, dutyUntil: String?
    public let latitude, longitude: Double
    public let distanceM: Int

    public var id: String { "\(latitude),\(longitude)" }
    public var about: String { [formatDistance(distanceM), address].compactMap(\.self).joined(separator: " · ") }
    public var emergencyNote: String {
        switch emergency {
        case true?: tr("Kaynakta acil servisi var yazıyor")
        case false?: tr("Kaynakta acil servisi yok yazıyor")
        case nil: tr("Acil servisi olup olmadığı yazmıyor")
        }
    }
    public var directions: URL { URL(string: "https://maps.apple.com/")!.appending(queryItems: [URLQueryItem(name: "daddr", value: id)]) }
}

/// contract/openapi.yaml, PlacesView.
public struct PlacesView: Decodable, Equatable, Sendable {
    public let test: Bool
    public let country: String?
    /// `off`, `failed` veya `listed`.
    public let duty: String
    public let places: [Place]
    public var onDuty: Bool { duty == "listed" }
}

public func formatDistance(_ metres: Int) -> String {
    if metres < 950 { return tr("yaklaşık {0} m", max(100, Int((Double(metres) / 100).rounded()) * 100)) }
    return tr("yaklaşık {0} km", String(format: "%.1f", Double(metres) / 1000).replacingOccurrences(of: ".", with: Language.decimal))
}

public func telephone(_ phone: String) -> URL? {
    let digits = phone.filter { $0.isASCII && $0.isNumber || $0 == "+" }
    return digits.isEmpty ? nil : URL(string: "tel:\(digits)")
}
