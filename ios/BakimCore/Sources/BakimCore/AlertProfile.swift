import Foundation

// Android'deki AlertProfile.kt ile aynı kurallar.

/// Uyarı sınırlarının duruma göre ayrı ayrı saklandığı takımlar. Düşük uyarısı hiçbirinde kapatılamaz.
public enum AlertProfile: String, Codable, CaseIterable, Sendable {
    case day, sleep, school, sport

    public var title: String {
        switch self {
        case .day: tr("Olağan")
        case .sleep: tr("Uyku")
        case .school: tr("Okul")
        case .sport: tr("Spor")
        }
    }

    /// Saati gelince kendiliğinden başlayabilenler; saatler çakışırsa önce yazan geçerlidir.
    public static let timed: [AlertProfile] = [.sleep, .school]
}

/// Her gün `from` ile `to` arası, gece yarısından beri dakika. Bitiş dahil değildir ve ertesi güne sarkabilir; ikisi aynıysa hiçbir an kapsanmaz.
public struct ProfileHours: Codable, Equatable, Sendable {
    public var from, to: Int

    public init(from: Int, to: Int) {
        self.from = from
        self.to = to
    }

    func contains(_ minute: Int) -> Bool { from <= to ? minute >= from && minute < to : minute >= from || minute < to }
}

public struct AlertProfiles: Codable, Equatable, Sendable {
    /// Kişinin elle geçtiği profil. Unutulmasın diye her zaman bir sonu vardır.
    struct Chosen: Codable, Equatable, Sendable { let profile: AlertProfile; let until: Date }

    /// Kişinin değiştirdiği ayarlar. Değiştirilmemiş profil Olağan profilin ayarlarını kullanır.
    private var own: [String: AlertSettings] = [:]
    private var timed: [String: ProfileHours] = [:]
    private var chosen: Chosen?

    public init() {}

    /// Elle seçilen profilin süresi, saat.
    public static let lengths = [1, 2, 4, 8]

    public subscript(_ profile: AlertProfile) -> AlertSettings {
        get { own[profile.rawValue] ?? own[AlertProfile.day.rawValue] ?? AlertSettings() }
        set { own[profile.rawValue] = newValue }
    }

    public func isOwn(_ profile: AlertProfile) -> Bool { own[profile.rawValue] != nil }

    public func hours(_ profile: AlertProfile) -> ProfileHours? { timed[profile.rawValue] }
    public mutating func set(_ hours: ProfileHours?, for profile: AlertProfile) { timed[profile.rawValue] = hours }

    /// `until`: elle seçildiyse biteceği an; saatine göre veya hiç seçim yokken nil.
    public func active(_ now: Date, zone: TimeZone = .current) -> (profile: AlertProfile, until: Date?) {
        // Telefonun saati geri alındıysa seçim, verilebilecek en uzun süreden fazla kalmaz.
        if let chosen, now < chosen.until, chosen.until.timeIntervalSince(now) <= Double(Self.lengths.last! * 3600) { return (chosen.profile, chosen.until) }
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = zone
        let parts = calendar.dateComponents([.hour, .minute, .weekday], from: now)
        let minute = parts.hour! * 60 + parts.minute!, weekend = parts.weekday == 1 || parts.weekday == 7
        let current = AlertProfile.timed.first { ($0 != .school || !weekend) && hours($0)?.contains(minute) == true }
        return (current ?? .day, nil)
    }

    public mutating func choose(_ profile: AlertProfile, hours: Int, now: Date) {
        chosen = Chosen(profile: profile, until: now.addingTimeInterval(Double(hours) * 3600))
    }

    public mutating func endChoice() { chosen = nil }
}
