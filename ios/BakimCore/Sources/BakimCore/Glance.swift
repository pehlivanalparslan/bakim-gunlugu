import Foundation

/// Anahtar zincirindeki kayıt: giriş, girişin reddedilip reddedilmediği ve son bilinen ölçüm.
public struct SavedSource: Codable, Equatable, Sendable {
    public let login: SourceLogin
    /// Kaynak girişi reddettiyse uygulama ve bileşen yeniden denemez; hesap kilitlenmesin.
    public var rejected: SourceError?
    public var last: GlucoseReading?
    /// Eski sürümün kaydında yoktur.
    public var export: ExportState?
    /// Ana ekran bileşenindeki küçük grafik için son saatler; eski kayıtlarda yoktur.
    public var recent: [GlucoseReading]?
    /// Kişinin yazdığı ad; yoksa kaynağın verdiği ad gösterilir.
    public var name: String?

    public var person: String? { name ?? login.person }

    public init(login: SourceLogin, last: GlucoseReading? = nil, export: ExportState? = nil) {
        self.login = login
        self.last = last
        self.export = export
    }

    /// `readings` eskiden yeniyedir ve boş olamaz.
    public mutating func keep(_ readings: [GlucoseReading]) {
        last = readings.last ?? last
        recent = LiveState(readings)?.recent
    }
}

/// Kilit ekranında bir anda gösterilecek durum.
public enum Glance: Equatable, Sendable {
    /// Bağlantı yok veya yeniden giriş gerekiyor.
    case needsApp
    case noData
    case current(GlucoseReading)
    /// Eski ölçüm büyük yazılmaz; bakan kişi onu şimdiki değer sanmasın.
    case stale(GlucoseReading)

    init(_ reading: GlucoseReading?, now: Date) {
        guard let reading else { self = .noData; return }
        self = reading.isStale(now: now) ? .stale(reading) : .current(reading)
    }
}

public struct GlancePlan: Sendable {
    public let entries: [(date: Date, glance: Glance)]
    /// nil: uygulama haber verene kadar yenilenmez.
    public let refresh: Date?
    public let recent: [GlucoseReading]

    /// Yeni veri gelmese de ölçüm 15 dakikayı geçince ekran kendiliğinden "eski"ye döner.
    public init(reading: GlucoseReading?, recent: [GlucoseReading] = [], now: Date) {
        self.recent = recent
        var list = [(date: now, glance: Glance(reading, now: now))]
        if let reading, case .current = list[0].glance {
            list.append((date: reading.time.addingTimeInterval(15 * 60 + 1), glance: .stale(reading)))
        }
        entries = list
        refresh = now.addingTimeInterval(max(300, nextPoll(lastReading: reading?.time, now: now, failures: 0)))
    }

    private init(needsAppAt now: Date) {
        entries = [(date: now, glance: .needsApp)]
        refresh = nil
        recent = []
    }

    /// Bileşenin tek yenilemesi. `update` kaydı değiştirir; giriş reddedilirse bir daha sorulmaz.
    public static func make(
        saved: SavedSource?, source: (SourceLogin) -> any GlucoseSource = { $0.makeSource() },
        update: (SourceLogin, (inout SavedSource) -> Void) -> Void, now: Date = .now
    ) async -> GlancePlan {
        guard let saved, saved.rejected == nil else { return GlancePlan(needsAppAt: now) }
        var last = saved.last, recent = saved.recent ?? []
        do {
            let readings = try await source(saved.login).readings(minutes: LiveState.historyMinutes)
            if let latest = readings.last, latest.time >= last?.time ?? .distantPast {
                last = latest
                recent = readings
                update(saved.login) { $0.keep(readings) }
            }
        } catch let error as SourceError where error.needsSignIn {
            update(saved.login) { $0.rejected = error }
            return GlancePlan(needsAppAt: now)
        } catch {
            // Bağlantı yoksa son bilinen ölçüm, saatiyle birlikte kalır.
        }
        return GlancePlan(reading: last, recent: recent, now: now)
    }
}
