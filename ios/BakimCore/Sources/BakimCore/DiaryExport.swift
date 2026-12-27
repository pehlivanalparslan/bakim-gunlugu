import Foundation
import Observation

/// Kişisel günlüğe gönderilen ölçümler (PUT /glucose).
public struct GlucoseUpload: Encodable, Equatable, Sendable {
    public struct Item: Encodable, Equatable, Sendable {
        let at: String
        let mgDl: Int
    }

    /// Sunucu bir istekte en çok bu kadar ölçüm alır.
    static let limit = 2000
    /// Sunucunun kabul ettiği değerler; dışındakiler sensör hatasıdır.
    static let accepted = 20...600

    public let source: String
    public let readings: [Item]

    init(source: String, _ readings: some Sequence<GlucoseReading>) {
        self.source = source
        // Aynı ölçüm iki telefondan gelse de bir kez saklansın diye zaman tam saniyeye indirilir.
        self.readings = readings.map {
            Item(at: Date(timeIntervalSince1970: $0.time.timeIntervalSince1970.rounded(.down)).formatted(.iso8601), mgDl: $0.mgdl)
        }
    }
}

/// Kullanıcının kaydetme seçimi ve aktarımın nerede kaldığı. Kaynağın girişiyle birlikte saklanır.
public struct ExportState: Codable, Equatable, Sendable {
    /// Kişinin seçimi. Seçmediyse günlüğün sahibinde açık, davetli kişide kapalıdır.
    public var choice: Bool?
    /// Birden çok günlüklü sunucuda ölçümlerin yazılacağı tek günlük (`DiaryLogin.who`); başka günlük açıkken hiçbir şey yazılmaz.
    public private(set) var diary: String?
    /// Nightscout'taki eski ölçümler gönderildi.
    public var historySent = false
    /// İnsülin kayıtlarının günlüğe aktarıldığı son an.
    public var insulinSentTo: Date?

    /// Sensörün günlüğünün sunucudaki kimliği; ölçümler o günlüğe yazılıyorsa bilinir.
    public var diaryId: String? {
        guard choice == true, let diary, let line = diary.lastIndex(of: "\n") else { return nil }
        return String(diary[diary.index(after: line)...])
    }

    public init(choice: Bool? = nil) { self.choice = choice }

    /// Kişi anahtarı `diary` açıkken çevirdi. Başka günlük için açık olan seçim buradan kapatılmaz.
    mutating func choose(_ on: Bool, for diary: String) {
        guard on || self.diary == nil || self.diary == diary else { return }
        // Yeni günlük eski kayıtları almadı.
        if self.diary != diary { (historySent, insulinSentTo) = (false, nil) }
        (choice, self.diary) = (on, diary)
    }

    private enum OldKeys: String, CodingKey { case on }

    /// Eski sürümde seçim `on` adındaydı ve hiç dokunulmamış anahtar da `false` yazılıyordu; yalnız açılmış olan seçim sayılır.
    public init(from decoder: any Decoder) throws {
        let values = try decoder.container(keyedBy: CodingKeys.self)
        let old = try decoder.container(keyedBy: OldKeys.self)
        choice = try values.decodeIfPresent(Bool.self, forKey: .choice) ?? (old.decodeIfPresent(Bool.self, forKey: .on) == true ? true : nil)
        diary = try values.decodeIfPresent(String.self, forKey: .diary)
        historySent = try values.decodeIfPresent(Bool.self, forKey: .historySent) ?? false
        insulinSentTo = try values.decodeIfPresent(Date.self, forKey: .insulinSentTo)
    }
}

/// Canlı ölçümleri, pompa ve Loop kayıtlarını kişisel günlüğe aktarır; kişi kapatmadıysa ve uygulama açıkken.
/// Sunucuya ulaşılamazsa sonraki okumada yeniden dener; kaynak son saatleri yeniden verdiği için kısa kopmalarda
/// kayıt kaybolmaz.
@MainActor @Observable
public final class DiaryExport {
    /// Saklanan durumu değiştirir. Bu arada kaynak değiştiyse hiçbir şey yapmamalıdır.
    public typealias Update = ((inout ExportState) -> Void) -> Void

    private static let day: TimeInterval = 86_400
    private static let historyDays = 90
    private static var needsSignIn: String { tr("Kaydedilemiyor. Günlük sekmesinden giriş yapın.") }

    private let diary: DayModel
    private var problem: String?
    private var insulinError: String?
    private var sentAt: Date?
    private var source: (any GlucoseSource)?
    private var sentFor: String?
    private var sent: Set<GlucoseReading> = []

    public init(diary: DayModel) { self.diary = diary }

    /// Kişisel günlük bağlı değilse veya kişi kayıt ekleyemiyorsa kaydedilecek yer yoktur.
    public var possible: Bool { diary.personal && diary.may("glucose", "write") }

    /// Davetli kişi kendi sensörünü bağlamış olabilir; onun ölçümleri sahibin günlüğüne kendiliğinden karışmaz.
    /// Birden çok günlük varsa bir çocuğun ölçümü ötekinin günlüğüne yazılmasın diye yalnız seçilmiş günlüğe kaydedilir;
    /// kişinin tek günlüğü varsa ve kendisininse seçim sorulmaz.
    public func isOn(_ state: ExportState) -> Bool {
        guard possible else { return false }
        if diary.person == nil { return state.choice ?? diary.owner }
        if let whom = state.diary { return state.choice == true && whom == diary.who }
        return state.choice != false && diary.owner && diary.account?.diaries.count == 1
    }

    public func choose(_ on: Bool, _ state: inout ExportState) {
        if diary.person != nil, let who = diary.who { state.choose(on, for: who) } else { state.choice = on }
    }

    /// Sonradan ikinci bir günlüğe katılırsa kayıtlar yine bu günlüğe gider.
    private func settle(_ state: ExportState, _ update: Update) {
        if diary.person != nil, state.diary == nil { update { choose(true, &$0) } }
    }

    /// Pompa kartındaki açıklama; yalnız birden çok günlük varken ve kapalıyken gerekir.
    public func pumpHint(_ state: ExportState) -> String? {
        guard possible, !isOn(state), let person = diary.person else { return nil }
        return tr("Kapalı. Yalnız pompa {0} için kullanılıyorsa açın; açınca dozlar bu günlüğe, yalnız bu günlük açıkken yazılır.", person)
    }

    public func status(_ state: ExportState) -> String {
        if diary.personal, !possible { return tr("Günlüğe ölçüm ekleme izniniz yok.") }
        if !possible { return tr("Raporlar için gerekir. Önce Günlük sekmesinden kişisel günlüğe bağlanın.") }
        if !isOn(state), let person = diary.person {
            return tr("Kapalı. Yalnız sensör {0} üzerindeyse açın; açınca ölçümler bu günlüğe, yalnız bu günlük açıkken yazılır.", person)
        }
        if !isOn(state) { return tr("Raporlar bu kayıtlardan çıkar. Yalnız ölçümler günlüğün sahibine aitse açın.") }
        if let problem { return problem }
        guard let sentAt else { return tr("Açık. Yeni ölçüm gelince kaydedilir.") }
        return tr("Son kayıt {0}. Uygulama açıkken kaydeder; günde en az iki kez ev ağındayken açın.", formatClock(sentAt))
    }

    /// Ölçümler kaydedilirken insülin takılabilir; ayrı gösterilir.
    public func insulinProblem(_ state: ExportState) -> String? { isOn(state) ? insulinError : nil }

    /// Günlük ekranındaki kart: kayıtlar nereden geliyor, neyi elle eklemek gerekiyor. `source` nil ise sensör bağlı değildir.
    /// Pompa ayrıca bağlıysa insülin yalnız oradan gelir.
    public func summary(_ state: ExportState, source: Vendor?, insulin: Bool, failed: Bool, pump: PumpModel? = nil) -> String {
        if let pump, let vendor = pump.login?.vendor {
            let glucose = source == nil ? tr("Sensör bağlı değil; şekeri \"+\" ile ekleyin.")
                : isOn(state) ? glucoseNote(source!, failed: failed) : tr("Şeker otomatik kaydedilmiyor; Canlı sekmesinden açabilirsiniz.")
            return diary.may("insulin") ? "\(glucose) \(pumpNote(pump, vendor))" : glucose
        }
        guard let source else {
            return tr("Sensör bağlı değil. Bağlarsanız şeker buraya kendiliğinden yazılır. Kayıtları \"+\" ile elle de ekleyebilirsiniz.")
        }
        guard isOn(state) else { return tr("Otomatik kayıt kapalı. Canlı sekmesinden açabilir veya kayıtları \"+\" ile ekleyebilirsiniz.") }
        let glucose = glucoseNote(source, failed: failed)
        guard diary.may("insulin") else { return glucose }
        let doses = !insulin ? tr("Bu kaynaktan insülin gelmez; dozları \"+\" ile ekleyin.")
            : insulinError ?? tr("Pompa dozları da otomatik gelir; onları elle yazmayın.")
        return "\(glucose) \(doses)"
    }

    private func glucoseNote(_ source: Vendor, failed: Bool) -> String {
        if let problem { problem }
        else if failed { tr("{0} okunamıyor. Nedeni Canlı sekmesinde yazar.", source.title) }
        else if let sentAt { tr("Şeker otomatik kaydediliyor. Son ölçüm {0}.", formatClock(sentAt)) }
        else { tr("Şeker otomatik kaydedilir. Yeni ölçüm bekleniyor.") }
    }

    private func pumpNote(_ pump: PumpModel, _ vendor: Vendor) -> String {
        if !isOn(pump.export) { return tr("Pompa dozları günlüğe kaydedilmiyor; dozları \"+\" ile ekleyin.") }
        if let error = pump.insulinError { return error.text(vendor) }
        if let insulinError { return insulinError }
        guard let log = pump.insulin, log.isLate(now: .now) else { return tr("Pompa dozları da otomatik gelir; onları elle yazmayın.") }
        if log.to <= log.from { return tr("{0} son 24 saat için insülin kaydı vermedi.", vendor.title) }
        return tr("Pompa dozları {0} kaynağından geç gelir; elle yazmayın, iki kez sayılabilir. Kayıtlar {1} zamanına kadar geldi.", vendor.title, log.untilText)
    }

    public func sendGlucose(_ latest: [GlucoseReading], from current: any GlucoseSource, _ login: SourceLogin,
                            _ state: ExportState, update: Update) async {
        let whom = diary.who
        if current !== source || whom != sentFor {
            source = current
            sentFor = whom
            sent = []
            sentAt = nil
        }
        problem = nil
        guard isOn(state), !latest.isEmpty else { return }
        if diary.signedOut {
            problem = Self.needsSignIn
            return
        }
        settle(state, update)
        do {
            // Nightscout eski kayıtları da tutar; ilk açılışta üç aylık rapor hemen dolsun.
            let history = login.vendor == .nightscout && !state.historySent
            let all = (history ? try await current.readings(minutes: Self.historyDays * 1440) : latest)
                .filter { GlucoseUpload.accepted.contains($0.mgdl) }
            let name = String([login.vendor.title, login.person].compactMap { $0 }.joined(separator: " · ").prefix(50))
            let new = all.filter { !sent.contains($0) }
            for start in stride(from: 0, to: new.count, by: GlucoseUpload.limit) {
                try Task.checkCancellation()
                let part = GlucoseUpload(source: name, new[start..<min(start + GlucoseUpload.limit, new.count)])
                try await diary.request(for: whom) { try await $0.saveGlucose(part) }
            }
            try Task.checkCancellation()
            sent = Set(all)
            sentAt = all.last?.time
            if !new.isEmpty { diary.received() }
            if history { update { $0.historySent = true } }
        } catch let error as DiaryError where !Task.isCancelled {
            problem = error.problem == .other ? error.message : Self.needsSignIn
        } catch is SourceError where !Task.isCancelled {
            problem = tr("Eski ölçümler {0} kaynağından alınamadı; yeniden denenecek.", login.vendor.title)
        } catch {}
    }

    /// Önce son 24 saat gönderilir, sonra son aktarımdan beri açık kalan günler (ilk seferde üç ay) gün gün tamamlanır.
    /// Yarıda kalırsa kaldığı günden sürer. Kaynağın henüz ulaşmadığı gün gönderilmiş sayılmaz.
    public func sendInsulin(_ latest: InsulinLog, from current: any InsulinSource, _ login: SourceLogin,
                            _ state: ExportState, update: Update) async {
        insulinError = nil
        // Oturum kapalıysa ölçümlerin durumu zaten giriş ister.
        guard isOn(state), diary.may("insulin"), !diary.signedOut else { return }
        let name = login.vendor.title, whom = diary.who
        guard !latest.incomplete else {
            insulinError = tr("İnsülin kaydedilemiyor: {0} bazı kayıtları eksik gönderdi.", name)
            return
        }
        settle(state, update)
        do {
            if let events = latest.forDiary(name) { try await diary.request(for: whom) { try await $0.savePumpEvents(events) } }
            let oldest = latest.from.addingTimeInterval(-Double(Self.historyDays - 1) * Self.day)
            var from = max(state.insulinSentTo ?? oldest, oldest)
            while from < latest.from {
                try Task.checkCancellation()
                let to = min(from.addingTimeInterval(Self.day), latest.from)
                // Eksik okunan eski gün atlanır; bir bozuk kayıt sonraki günleri engellemesin.
                let log = try await current.insulin(from: from, to: to)
                if let events = log.forDiary(name) {
                    try Task.checkCancellation()
                    try await diary.request(for: whom) { try await $0.savePumpEvents(events) }
                }
                try Task.checkCancellation()
                if log.to > from { update { $0.insulinSentTo = min(to, log.to) } }
                if log.to < to { return diary.received() }
                from = to
            }
            try Task.checkCancellation()
            if latest.to > latest.from { update { $0.insulinSentTo = latest.to } }
            diary.received()
        } catch let error as DiaryError where !Task.isCancelled {
            insulinError = error.problem == .other ? tr("İnsülin: {0}", error.message) : nil
        } catch is SourceError where !Task.isCancelled {
            insulinError = tr("Eski insülin kayıtları {0} kaynağından alınamadı; yeniden denenecek.", name)
        } catch {}
    }
}
