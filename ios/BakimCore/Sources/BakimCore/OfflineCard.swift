import Foundation

/// Acil durum kartının telefondaki şifreli kopyası. Yalnız kartı içerir; belge, not ve ölçüm içermez.
public struct OfflineCard: Codable, Equatable, Sendable {
    public let address, syncedAt: String
    public var card: CareView.Card
    /// Birden çok günlük varsa kimin kartı olduğu.
    public var person: String?

    public init(address: String, syncedAt: String, card: CareView.Card, person: String? = nil) {
        self.person = person
        self.address = address
        self.syncedAt = syncedAt
        self.card = card
    }

    /// Kopya sınırsız açılmaz: yenilenmeyen kartta eski telefon veya plan kalabilir.
    public func canOpen(_ now: Date) -> Bool { card.offlineUntil.map { now < date($0) } ?? false }

    /// Plan internetsizken de dolabilir; sunucunun eski yanıtına güvenilmez.
    public func status(_ now: Date) -> String {
        guard let until = card.card?.validUntil else { return "undated" }
        if until < turkeyDay(now) { return "expired" }
        return card.status == nil || card.status == "expired" ? "ok" : card.status!
    }

    /// Telefonun saati geri alınmışsa süreler güvenilmezdir.
    public func clockWrong(_ now: Date) -> Bool { now.addingTimeInterval(300) < date(syncedAt) }
}
