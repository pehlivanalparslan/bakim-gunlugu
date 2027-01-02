import Foundation

/// Uzman randevuları. Randevunun kimliğini telefon üretir; yinelenen istek ikinci randevu oluşturmaz.
public protocol AppointmentDiary: Sendable {
    /// Sunucuda kapalıysa veya sunucu eskiyse nil.
    func appointments() async throws -> AppointmentsView?
    func professionals(visit: String) async throws -> [Professional]
    func previewSharing(_ sharing: SharingInput) async throws -> SharedRecords
    func book(id: String, _ booking: Booking) async throws
    func cancelAppointment(id: String) async throws
    func share(id: String, _ sharing: SharingInput) async throws
    func stopSharing(id: String) async throws
    /// Uzmanın şu anda gördükleri.
    func sharedRecords(id: String) async throws -> SharedRecords
    func joinCall(id: String) async throws -> CallPage
}

/// Bilgilendirme, acil durum, bölüm ve süre metinleri sunucudan gelir; her istemcide aynıdır. `sample`: uzmanlar uydurmadır.
public struct AppointmentsView: Decodable, Equatable, Sendable {
    public struct Notice: Decodable, Equatable, Sendable { public let version: String; public let lines: [String] }
    public struct Option: Decodable, Equatable, Sendable { public let code, name: String }
    public struct Part: Decodable, Equatable, Sendable { public let code, name, description: String; public let allowed: Bool }

    public let sample: Bool
    public let now: String
    public let mayBook, needsPlan: Bool
    public let emergency: String
    public let notice: Notice
    public let kinds: [Option]
    public let parts: [Part]
    public let days: [Int]
    public let keeps: [Option]
    public let appointments: [Appointment]

    public var ahead: [Appointment] { appointments.filter(\.ahead) }
    public var past: [Appointment] { Array(appointments.filter { !$0.ahead }.prefix(3)) }
    /// Hiçbir kayıt kendiliğinden seçili gelmez; en kısa dönem ve süre önerilir.
    public var nothingShared: SharingInput { SharingInput(parts: [], days: days.first ?? 7, keep: keeps.first?.code ?? "", consent: false) }
}

/// Kapalı sunucunun yanıtında yalnız `enabled` vardır.
struct AppointmentsReply: Decodable {
    let view: AppointmentsView?

    private enum Key: CodingKey { case enabled }

    init(from decoder: any Decoder) throws {
        let enabled = try decoder.container(keyedBy: Key.self).decode(Bool.self, forKey: .enabled)
        view = enabled ? try AppointmentsView(from: decoder) : nil
    }
}

public struct Professional: Decodable, Equatable, Identifiable, Sendable {
    public struct Institution: Decodable, Equatable, Sendable { public let name, address, phone: String }

    public let id, kind, kindName, name, specialty: String
    public let about: String?
    public let minutes: Int
    public let institution: Institution?
    /// Diller ve boş saatler randevunun içindeki uzmanda yoktur.
    public let languages, slots: [String]?

    /// Boş saatlerin Türkiye günleri, sırayla.
    public var slotDays: [String] { (slots ?? []).reduce(into: []) { days, slot in if days.last != turkeyDay(date(slot)) { days.append(turkeyDay(date(slot))) } } }
    public func slots(on day: String) -> [String] { (slots ?? []).filter { turkeyDay(date($0)) == day } }
    public var languageNames: String { (languages ?? []).map { $0 == "tr" ? tr("Türkçe") : $0 == "en" ? tr("İngilizce") : $0 }.joined(separator: ", ") }
}

public struct Appointment: Decodable, Equatable, Identifiable, Sendable {
    public static let online = "online"

    public let id: String
    public let professional: Professional
    public let visit, startsAt, endsAt, state: String
    public let joinFrom, reason: String?
    public let bookedBy: String
    public let sharing: RecordSharing?

    public var joinable: Bool { state == "joinable" }
    public var ahead: Bool { joinable || state == "upcoming" }
    public var visitName: String { visit == Self.online ? tr("Görüntülü görüşme") : tr("Yüz yüze") }
    public var status: String? {
        switch state {
        case "joinable": tr("Katılabilirsiniz")
        case "cancelled": tr("İptal edildi")
        case "past": tr("Geçti")
        default: nil
        }
    }
    /// Başlamış görüşme iptal edilemez.
    public func cancellable(now: String) -> Bool { ahead && date(now) < date(startsAt) }
}

public struct RecordSharing: Decodable, Equatable, Sendable {
    public let parts, names: [String]
    public let days: Int
    public let keep, opensAt, until: String
    public let open, ended: Bool
    public let givenBy: String

    public var text: String {
        tr("{0} (son {1} gün).", names.joined(separator: ", "), days) + " "
            + (open ? tr("Uzman şu anda görebilir, {0} zamanında kapanır.", formatDateTime(until)) : tr("{0} ile {1} arasında görünür.", formatDateTime(opensAt), formatDateTime(until)))
    }
}

/// Seçim değişince eski rıza geçmez.
public struct SharingInput: Encodable, Equatable, Sendable {
    public private(set) var parts: [String]
    public private(set) var days: Int
    public private(set) var keep: String
    public var consent: Bool

    public func toggled(_ part: String) -> Self { changed { $0.parts = parts.contains(part) ? parts.filter { $0 != part } : parts + [part] } }
    public func within(days: Int) -> Self { changed { $0.days = days } }
    public func until(_ keep: String) -> Self { changed { $0.keep = keep } }

    private func changed(_ change: (inout Self) -> Void) -> Self {
        var next = self
        change(&next)
        next.consent = false
        return next
    }

    func sameRecords(_ other: Self?) -> Bool { parts == other?.parts && days == other?.days && keep == other?.keep }

    /// Onaylanmamış seçim gönderilmez.
    func check() throws {
        if !parts.isEmpty, !consent { throw InvalidEntry(message: tr("Seçtiğiniz kayıtların gösterilmesini onaylayın veya hiçbirini seçmeyin.")) }
    }
}

public struct SharedRecords: Decodable, Equatable, Sendable {
    public struct Section: Decodable, Equatable, Sendable { public let title: String; public let lines: [String] }
    public let sections: [Section]
}

public struct Booking: Encodable, Equatable, Sendable {
    let professional, visit, startsAt: String
    let reason: String?
    let informed, notEmergency: Bool
    let version: String
    let sharing: SharingInput?
}

/// Alınmakta olan randevu. Yanıtı kaybolan istek aynı `id` ile yinelenir.
public struct BookingDraft: Equatable, Sendable {
    public static let maxReason = 500

    public let id: String
    public let person: Professional
    public let slot: String
    public var reason = ""
    public var sharing: SharingInput
    public var informed = false
    public var notEmergency = false

    init(_ person: Professional, _ slot: String, _ view: AppointmentsView) {
        (id, self.person, self.slot, sharing) = (UUID().uuidString, person, slot, view.nothingShared)
    }

    func booking(_ view: AppointmentsView) throws -> Booking {
        try sharing.check()
        guard notEmergency else { throw InvalidEntry(message: tr("Randevu acil durum için değildir. Durum acil değilse işaretleyin, acilse 112'yi arayın.")) }
        guard informed else { throw InvalidEntry(message: tr("Randevu almak için bilgilendirmeyi okuyup kabul edin.")) }
        let reason = reason.trimmingCharacters(in: .whitespacesAndNewlines)
        return Booking(professional: person.id, visit: Appointment.online, startsAt: slot, reason: reason.isEmpty ? nil : reason, informed: informed, notEmergency: notEmergency,
                       version: view.notice.version, sharing: sharing.parts.isEmpty ? nil : sharing)
    }
}

public struct VideoCall: Codable, Equatable, Sendable {
    let sample: Bool
    let url, ticket: String?
    let endsAt: String
}

/// Sunucunun uygulama içinde açılan görüşme sayfası. Giriş bileti adrese yazılmaz; sayfa açılınca `start` ile verilir.
public struct CallPage: Equatable, Sendable {
    public let address: URL
    let call: VideoCall
    /// Evdeki sunucuyu tanıtan kod; buluttaki sunucuda nil'dir ve sertifikayı iOS denetler.
    let code: String?

    public var pinned: Bool { code != nil }
    public func knows(certificate: Data) -> Bool { code != nil && serverCode(certificate) == code }

    /// Kamera, mikrofon ve sertifika izni yalnız bu sunucunun sayfasına verilir.
    public func owns(_ url: URL?) -> Bool { url.map { owns(scheme: $0.scheme ?? "", host: $0.host() ?? "", port: $0.port ?? 0) } ?? false }
    /// WebKit varsayılan kapıyı 0 olarak verir.
    public func owns(scheme: String, host: String, port: Int) -> Bool {
        func real(_ port: Int?) -> Int { port.flatMap { $0 == 0 ? nil : $0 } ?? (address.scheme == "https" ? 443 : 80) }
        return !host.isEmpty && scheme == address.scheme && host == address.host() && real(port) == real(address.port)
    }

    /// Sayfanın kodu sayfadan biraz sonra hazır olabilir; 10 saniye beklenir.
    public func start(who: String) -> String {
        struct Start: Encodable { let call: VideoCall; let who, language: String }
        let encoder = JSONEncoder()
        encoder.outputFormatting = .withoutEscapingSlashes
        let start = (try? encoder.encode(Start(call: call, who: who, language: Language.code))).map { String(decoding: $0, as: UTF8.self) } ?? "{}"
        return "(function go(n){if(window.bakimGorusme)window.bakimGorusme(\(start));else if(n)setTimeout(function(){go(n-1)},100)})(100)"
    }
}
