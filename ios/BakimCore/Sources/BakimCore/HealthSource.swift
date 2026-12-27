import Foundation

// iPhone'daki Sağlık uygulamasında başka bir uygulamanın yazdığı şeker ve insülin: Loop, Trio, xDrip4iOS, Dexcom… Bu uygulamanın kendi
// yazdıkları (HealthGlucose) okunmaz. HealthKit yalnız App hedefindedir (AppleHealthRecords.swift); kurallar burada sınanır.

/// Kayıtları okunacak uygulama. Şifre yoktur; izni kişi iOS'un ekranında verir.
public struct HealthLogin: Codable, Equatable, Sendable {
    public let bundle: String
    public let app: String
    /// Uygulama insülin de yazıyor.
    public let insulin: Bool

    public init(bundle: String, app: String, insulin: Bool) {
        self.bundle = bundle
        self.app = app
        self.insulin = insulin
    }

    public func makeSource(_ records: any HealthRecords) -> any GlucoseSource {
        insulin ? HealthInsulinSource(login: self, records: records) : HealthGlucoseSource(login: self, records: records)
    }

    /// Seçilebilecek uygulamalar: pompada insülin, sensörde şeker yazanlar.
    public static func choices(glucose: [HealthApp], insulin: [HealthApp], forPump: Bool) -> [HealthLogin] {
        let givers = Set(insulin.map(\.bundle))
        return (forPump ? insulin : glucose).map { HealthLogin(bundle: $0.bundle, app: $0.name, insulin: givers.contains($0.bundle)) }
            .sorted { ($0.app, $0.bundle) < ($1.app, $1.bundle) }
    }
}

/// Sağlık'a kayıt yazmış bir uygulama.
public struct HealthApp: Equatable, Sendable {
    public let bundle, name: String

    public init(bundle: String, name: String) {
        self.bundle = bundle
        self.name = name
    }
}

/// Sağlık'taki bir insülin kaydı.
public struct HealthDose: Equatable, Sendable {
    public enum Kind: Equatable, Sendable { case bolus, basal, suspended }

    public let id: String
    public let start, end: Date
    public let units: Double
    public let kind: Kind
    public let automatic: Bool

    public init(id: String, start: Date, end: Date, units: Double, kind: Kind, automatic: Bool = false) {
        self.id = id
        self.start = start
        self.end = end
        self.units = units
        self.kind = kind
        self.automatic = automatic
    }
}

/// Sağlık'tan okuma. Telefon kilitliyken kayıtlar şifrelidir; okunamazsa SourceError.offline atar.
public protocol HealthRecords: Sendable {
    /// Eskiden yeniye; mg/dL. Elle girilen ölçüm verilmez.
    func glucose(_ bundle: String, from: Date, to: Date) async throws -> [(time: Date, mgdl: Double)]
    func insulin(_ bundle: String, from: Date, to: Date) async throws -> [HealthDose]
    /// Uygulamanın en son yazdığı insülin kaydının bitişi.
    func lastInsulin(_ bundle: String) async throws -> Date?
}

/// Bileşen ve saat Sağlık'ı okuyamaz; son bilinen ölçümü gösterirler.
struct NoHealthRecords: HealthRecords {
    func glucose(_ bundle: String, from: Date, to: Date) async throws -> [(time: Date, mgdl: Double)] { throw SourceError.offline }
    func insulin(_ bundle: String, from: Date, to: Date) async throws -> [HealthDose] { throw SourceError.offline }
    func lastInsulin(_ bundle: String) async throws -> Date? { throw SourceError.offline }
}

/// Uygulama dozu bitince ve birkaç dakika geç yazar; son kayıttan önceki bu sürede yazılmamış bir doz olabilir.
private let writeDelay: TimeInterval = 10 * 60
/// Kendi hızında verilen en büyük bolus bile bundan kısa sürer.
private let extendedAfter: TimeInterval = 30 * 60

private func healthReadings(_ login: HealthLogin, _ records: any HealthRecords, minutes: Int) async throws -> [GlucoseReading] {
    let now = Date.now
    return inOrder(try await records.glucose(login.bundle, from: now.addingTimeInterval(-Double(minutes) * 60), to: now).map {
        guard (1...1000).contains($0.mgdl) else { throw SourceError.serviceChanged }
        return GlucoseReading(time: $0.time, mgdl: clamped($0.mgdl), trend: nil)
    })
}

final class HealthGlucoseSource: GlucoseSource {
    private let login: HealthLogin
    private let records: any HealthRecords

    init(login: HealthLogin, records: any HealthRecords) {
        self.login = login
        self.records = records
    }

    func readings(minutes: Int) async throws -> [GlucoseReading] { try await healthReadings(login, records, minutes: minutes) }
}

final class HealthInsulinSource: InsulinSource {
    private let login: HealthLogin
    private let records: any HealthRecords

    init(login: HealthLogin, records: any HealthRecords) {
        self.login = login
        self.records = records
    }

    func readings(minutes: Int) async throws -> [GlucoseReading] { try await healthReadings(login, records, minutes: minutes) }

    func insulin(from: Date, to: Date) async throws -> InsulinLog {
        let doses = try await records.insulin(login.bundle, from: from, to: to)
        let last = try await records.lastInsulin(login.bundle)
        let boluses = doses.filter { $0.kind == .bolus && $0.start >= from && $0.start < to }.map { dose in
            Bolus(id: dose.id, time: dose.start, units: dose.units, requested: nil, automatic: dose.automatic,
                  extended: dose.end.timeIntervalSince(dose.start) > extendedAfter, enteredBy: login.app)
        }
        // Süresi olmayan bazal, kalemle yapılan uzun etkili dozdur; hıza çevrilemez.
        let basals = doses.filter { $0.kind != .bolus && $0.end.timeIntervalSince($0.start) >= 1 && $0.start < to }.map { dose in
            let hourly = (dose.units / dose.end.timeIntervalSince(dose.start) * 3600 * 1000).rounded() / 1000
            return Basal(id: dose.id, start: dose.start, end: dose.end, rate: dose.kind == .suspended ? .suspended : .unitsPerHour(hourly))
        }
        return InsulinLog(boluses: boluses.sorted { $0.time > $1.time }, basals: basals.sorted { $0.start > $1.start }, incomplete: false,
                          from: from, to: min(to, last.map { $0.addingTimeInterval(-writeDelay) } ?? from))
    }
}
