import Foundation

/// contract/openapi.yaml, Me. İzin adları sunucudan gelir; tanınmayan izin yok sayılır.
public struct Me: Decodable, Equatable, Sendable {
    public let id, name, roleName: String
    public let owner: Bool
    public let permissions: [String]
    public let until: String?
}

public struct RoleInfo: Decodable, Equatable, Sendable {
    public let code, name: String
    public let days, maxDays: Int
    public let permissions: [String]
}

public struct PermissionInfo: Decodable, Equatable, Sendable {
    public let code, name, description: String
    public let action: Bool
    public let needs: [String]?
}

public struct MemberInput: Encodable, Equatable, Sendable {
    public let name, role: String
    public let permissions: [String]
    public let until: String
}

public struct Member: Decodable, Equatable, Sendable {
    public let id, name, role, roleName: String
    public let permissions: [String]
    public let until, status: String
    public let invitedUntil: String?
    public let editable: Bool?
}

public struct MembersView: Decodable, Equatable, Sendable {
    public let now, ownerName: String
    public let roles: [RoleInfo]
    public let permissions: [PermissionInfo]
    public let members: [Member]
}

/// SwiftUI.SharePreview ile karışmasın diye sözleşmedeki addan farklıdır.
public struct AccessPreview: Decodable, Equatable, Sendable {
    public struct Line: Decodable, Equatable, Sendable {
        public let shared: Bool
        public let title, answer, text: String
    }

    public let text: String
    public let lines: [Line]
}

public struct Invite: Decodable, Equatable, Sendable { public let code, validUntil: String }

/// Kimin neyi ne zaman yaptığı; görev geçmişinde ve erişim geçmişinde aynıdır.
public struct HistoryLine: Decodable, Equatable, Sendable { public let at, person, text: String }

public struct AccessHistory: Decodable, Equatable, Sendable { public let days: Int; public let lines: [HistoryLine] }

public let memberStatuses = [
    "new": tr("Davet edilmedi"), "invited": tr("Davet bekliyor"), "active": tr("Erişimi var"), "ending": tr("Yakında bitiyor, izinleri gözden geçirin"),
    "ended": tr("Süresi doldu, erişim yok"), "withdrawn": tr("Erişim bitirildi"),
]

/// Kişi formu. `id` form açılınca bir kez üretilir. Seçenekler, roller ve süre sınırları sunucudan gelir.
public struct MemberDraft: Equatable, Sendable {
    public let id: String
    public let saved: Member?
    public private(set) var role: String?
    public var name = ""
    public private(set) var permissions: [String] = []
    public var date = ""
    public var time = ""

    public init() {
        id = UUID().uuidString.lowercased()
        saved = nil
    }

    init(_ member: Member, _ view: MembersView) {
        id = member.id
        saved = member
        role = member.role
        name = member.name
        permissions = Self.available(member.permissions, view)
        end(BakimCore.date(member.until))
    }

    /// Daha önce davet edilmemişse kaydedince davet kodu alınır.
    public var fresh: Bool { saved == nil || saved?.status == "new" }

    public mutating func choose(_ next: RoleInfo, _ view: MembersView) {
        role = next.code
        permissions = Self.available(next.permissions, view)
        end(BakimCore.date(view.now).addingTimeInterval(Double(next.days) * 86_400))
    }

    /// Seçilen iznin gerektirdikleri birlikte açılır; kapatılana bağlı olanlar birlikte kapanır.
    public mutating func set(_ permission: PermissionInfo, _ on: Bool, _ all: [PermissionInfo]) {
        if on {
            for code in [permission.code] + (permission.needs ?? []) where !permissions.contains(code) { permissions.append(code) }
        } else {
            permissions.removeAll { code in code == permission.code || all.first { $0.code == code }?.needs?.contains(permission.code) == true }
        }
    }

    func input() throws -> MemberInput {
        guard let role else { throw InvalidEntry(message: tr("Rol seçin.")) }
        let name = name.trimmingCharacters(in: .whitespacesAndNewlines)
        if name.isEmpty { throw InvalidEntry(message: tr("Kişinin adını yazın.")) }
        if permissions.isEmpty { throw InvalidEntry(message: tr("En az bir izin seçin.")) }
        return MemberInput(name: name, role: role, permissions: permissions, until: "\(date)T\(time):00+03:00")
    }

    private mutating func end(_ moment: Date) { (date, time) = (turkeyDay(moment), turkeyTime(moment)) }

    /// Kişi kendisinde olmayan izni veremez; sunucu onu seçenek olarak göndermez.
    private static func available(_ codes: [String], _ view: MembersView) -> [String] {
        codes.filter { code in view.permissions.contains { $0.code == code } }
    }
}
