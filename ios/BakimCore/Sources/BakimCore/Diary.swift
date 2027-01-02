#if canImport(CryptoKit)
import CryptoKit
#else
import Crypto
#endif
import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
#if canImport(Security)
import Security
#endif

/// Günlük sunucusu. Hatalar DiaryError'a çevrilir.
public protocol Diary: HealthDiary, PeopleDiary, AppointmentDiary {
    /// `name` yoksa günlük sahibi girer.
    func signIn(name: String?, password: String) async throws
    /// Davet edilen kişi şifresini kendisi belirler. Kişinin girişte kullanacağı adını döndürür.
    func join(invite: String, password: String) async throws -> String
    /// Giriş yapan kişi ve izinleri. Örnek kipte ve eski sunucuda nil: kısıtlama yoktur.
    func me() async throws -> Me?
    func signOut() async throws
    func day(_ day: String) async throws -> DayView
    func saveEntry(id: String, _ entry: Entry) async throws
    func deleteEntry(id: String) async throws
    func setSeparate(id: String, otherId: String, separate: Bool) async throws
    /// Aynı kaynak ve zamandaki ölçüm yinelenmez.
    func saveGlucose(_ glucose: GlucoseUpload) async throws
    /// Yinelenebilir; aynı liste ikinci kez gönderilince bir şey değişmez.
    func savePumpEvents(_ events: PumpEvents) async throws
    func report(days: Int) async throws -> Report
    func meals(days: Int) async throws -> MealOutcomes
    func frequentMeals() async throws -> [FrequentMeal]
    func saveTarget(_ target: Target) async throws
    /// Henüz girilmediyse nil.
    func doseSettings() async throws -> DoseSettings?
    /// K/İ ve İDF'nin kayıtlardan tahmini; ayarı değiştirmez.
    func doseEstimate() async throws -> DoseEstimate
    /// İsteğe bağlı yapay zeka yorumu; eski sunucuda yoktur.
    func ai() async throws -> AiView
    func saveAi(on: Bool) async throws -> AiView
    /// `again`: aynı kayıtlar için saklanan yorum yerine yenisi istenir.
    func askAiNow(again: Bool) async throws -> AiAnswer
    func askAiEstimate(again: Bool) async throws -> AiAnswer
    /// Yalnız seçilenleri uygular; değer artık geçerli değilse hiçbiri uygulanmaz.
    func applyEstimate(_ changes: DoseChanges) async throws -> DoseSettings
    /// Oranları son değişiklikten öncekine döndürür.
    func restoreRatios() async throws -> DoseSettings
    func saveDoseSettings(_ settings: DoseSettings) async throws
    /// Sunucuda kayıt oluşturmaz.
    func now(_ question: NowQuestion) async throws -> NowAdvice
    func foods() async throws -> FoodTable
    /// Aynı adla kaydedilen besin eskisinin yerine geçer.
    func saveFood(id: String, _ food: OwnFood) async throws
    func deleteFood(id: String) async throws
    /// Günlükteki kayıtlardan bağımsızdır; sunucu dışarıya kullanıcıyla ilgili bilgi göndermez.
    func news() async throws -> NewsView
    /// Sunucu fotoğrafı ve sonucu saklamaz.
    func readPhoto(_ jpeg: Data) async throws -> PhotoResult
    func care() async throws -> CareView
    func saveCare(id: String, _ record: CareRecord) async throws
    func deleteCare(id: String) async throws
    func saveCard(_ card: CareCard) async throws
    func checkExercise(_ check: ExerciseCheck) async throws -> CareAdvice
    func tasks() async throws -> TasksView
    func createTask(id: String, _ task: TaskInput) async throws
    func readTask(id: String) async throws
    /// `request` aynı işlemin yeniden denenmesinde değişmez.
    func act(task: String, request: String, _ action: TaskAction) async throws
    func members() async throws -> MembersView
    /// Sunucuda kayıt oluşturmaz.
    func previewMember(_ input: MemberInput) async throws -> AccessPreview
    func saveMember(id: String, _ input: MemberInput) async throws
    func inviteMember(id: String) async throws -> Invite
    func withdrawMember(id: String) async throws
    func nameOwner(_ name: String) async throws
    func accessHistory() async throws -> AccessHistory
    func moveSupply(id: String, _ move: SupplyMove) async throws
    func sleep(days: Int) async throws -> SleepReport
    func saveSleepHours(_ hours: SleepHours) async throws
    func visit(days: Int) async throws -> VisitSummary
    /// Şekeri izleyen kişilerin son haberi.
    func attention() async throws -> AttentionView
    func tell(_ kind: AttentionKind) async throws
    /// Yalnız kendi haberini geri alır.
    func withdrawAttention() async throws
}

public struct DiaryError: Error, Equatable {
    public enum Problem: Sendable { case signedOut, wrongPassword, other }

    public let problem: Problem
    /// Kullanıcıya gösterilir.
    public let message: String

    init(_ message: String, _ problem: Problem = .other) {
        self.problem = problem
        self.message = message
    }
}

/// Kişisel günlüğün bağlantısı. Yalnız telefonun anahtar zincirinde saklanır; `password` yalnız kullanıcı isterse.
/// `code` evdeki sunucuyu tanıtır; buluttaki sunucuda boştur. `many` doğruysa sunucuda birden çok günlük vardır: `name` kullanıcı
/// adıdır, açık olan günlük `diary`, o günlüğün kime ait olduğu `person`.
public struct DiaryLogin: Codable, Equatable, Sendable {
    public let address: String
    public let code: String
    public var password: String?
    /// Yoksa günlük sahibidir; ayrı hesaplardan önce saklanan bağlantıda da yoktur.
    public var name: String?
    /// Eski sürümde saklanan bağlantıda bu üçü yoktur.
    public var many: Bool?
    public var diary, person: String?

    /// Birinin ekranı, formu veya hatırlatması diğerine taşınmasın diye karşılaştırılır.
    public var who: String { "\(address) \(name ?? "")" + (many == true ? "\n\(diary ?? "")" : "") }

    /// Adres veya kod geçerli değilse DiaryError fırlatır. Bağlantı her zaman HTTPS'tir.
    public init(address: String, code: String, password: String?) throws {
        var text = address.trimmingCharacters(in: .whitespacesAndNewlines)
        if text.hasPrefix("https://") { text.removeFirst("https://".count) }
        if text.hasSuffix("/") { text.removeLast() }
        guard let parts = URLComponents(string: "https://" + text, encodingInvalidCharacters: false),
              let host = parts.encodedHost, !host.isEmpty, parts.user == nil, parts.password == nil, parts.path.isEmpty,
              parts.query == nil, parts.fragment == nil, (1...65535).contains(parts.port ?? 443) else {
            throw DiaryError(tr("Adresi sunucunun yazdığı gibi yazın, örneğin 192.168.1.20:8443."))
        }
        // Türkçe klavye ve dil ayarında da "i" harfi "I" olur.
        let letters = code.uppercased(with: Locale(identifier: "en_US_POSIX")).filter { $0 != "-" && !$0.isWhitespace }
        guard letters.isEmpty || letters.count == 16 && letters.allSatisfy(codeLetters.contains) else {
            throw DiaryError(tr("Güvenlik kodu 16 harf ve rakamdan oluşur, örneğin ABCD-EFGH-JKLM-NP23."))
        }
        self.address = "\(host):\(parts.port ?? (letters.isEmpty ? 443 : 8443))"
        self.code = letters
        self.password = password
    }

    public func makeDiary() -> any Diary { DiaryClient(baseURL: URL(string: "https://\(address)")!, code: code.isEmpty ? nil : code, diary: diary) }
}

/// `code` varsa bağlantı yalnız sertifikası bu koda uyan sunucuyla kurulur; şifre ve kayıtlar başkasına gitmez.
/// Kod yoksa sertifikayı telefonun güvendiği bir kuruluş vermiş ve adres için yazılmış olmalıdır; örnek kipte HTTP kullanılır.
public final class DiaryClient: Diary {
    private struct Session: Decodable { let personal, accountExists: Bool; let signedIn: Bool?; let me: Me?; let manyDiaries: Bool?; let consent: ConsentInfo? }
    private struct Credentials: Encodable { let password: String; let name: String? }
    private struct Problem: Decodable { let detail: String? }

    private let baseURL: URL
    private let code: String?
    private let session: URLSession
    private let diary: String?
    private let cookies: CookieJar
    private let last = LastConsent()

    /// `diary`: birden çok günlüklü sunucuda isteklerin gideceği günlük.
    public convenience init(baseURL: URL, code: String? = nil, diary: String? = nil) {
        self.init(baseURL, code, diary, CookieJar())
    }

    private init(_ baseURL: URL, _ code: String?, _ diary: String?, _ cookies: CookieJar) {
        self.baseURL = baseURL
        self.code = code
        self.diary = diary
        self.cookies = cookies
        // Oturum çerezi ve kayıtlar yalnız bellektedir. Çerezleri CookieJar taşır.
        let configuration = URLSessionConfiguration.ephemeral
        configuration.httpCookieStorage = nil
        configuration.httpShouldSetCookies = false
        configuration.requestCachePolicy = .reloadIgnoringLocalCacheData
        // Evdeki adres yerel ağdadır; telefonun vekil sunucusu kullanılmaz.
        configuration.connectionProxyDictionary = [:]
        session = URLSession(configuration: configuration, delegate: OnlyThisServer(code: code), delegateQueue: nil)
    }

    deinit { session.finishTasksAndInvalidate() }

    /// İstek belirteci de bu ilk yanıtla gelir.
    @discardableResult
    private func checkServer() async throws -> Session {
        let state = try await state()
        guard state.personal else { throw DiaryError(tr("Bu sunucu kişisel günlük değil, örnek veri gösteriyor.")) }
        if state.manyDiaries == true, !state.accountExists {
            throw DiaryError(tr("Bu sunucuda henüz hesap yok. İlk hesabı sunucunun web sayfasından kurulum koduyla açın."))
        }
        guard state.accountExists else {
            throw DiaryError(tr("Günlüğün şifresi henüz belirlenmemiş. Önce bilgisayardaki web ekranından şifre belirleyin."))
        }
        return state
    }

    private func state() async throws -> Session {
        let state: Session = try await get(["session"])
        last.value = state.consent
        return state
    }

    // MARK: Hesap ve günlükler

    public func server() async throws -> ServerInfo {
        let state = try await checkServer()
        return ServerInfo(many: state.manyDiaries == true, consent: state.consent)
    }
    public func open(_ diary: String?) -> any Diary { DiaryClient(baseURL, code, diary, cookies) }
    public func account() async throws -> Account { try await get(["account"]) }
    public func lookAtInvite(_ code: String) async throws -> InviteInfo {
        try decode(await ask("POST", ["people", "invite"], body: JSONEncoder().encode(["code": code]), failed: Self.offline))
    }
    public func signUp(_ person: NewPerson) async throws -> String {
        struct Reply: Decodable { let recoveryCode: String }
        let reply: Reply = try decode(await ask("POST", ["people"], body: JSONEncoder().encode(person),
                                                failed: tr("Yanıt alınamadı. Hesap açılmış olabilir; kullanıcı adınız ve şifrenizle giriş yapmayı deneyin.")))
        return reply.recoveryCode
    }
    public func joinDiary(_ code: String) async throws -> DiaryChoice {
        try decode(await ask("POST", ["account", "join"], body: JSONEncoder().encode(["code": code]), failed: Self.offline))
    }
    public func createDiary(_ person: String) async throws -> DiaryChoice {
        try decode(await ask("POST", ["account", "diaries"], body: JSONEncoder().encode(["name": person]),
                             failed: tr("Kurulduğu doğrulanamadı. Yeniden denemeden önce günlük listesine bakın.")))
    }
    public var consent: ConsentInfo? { last.value }
    public func giveConsent(_ version: String) async throws {
        struct Given: Encodable { let version: String; let health = true, abroad = true, entitled = true }
        _ = try await ask("PUT", ["consent"], body: JSONEncoder().encode(Given(version: version)), failed: Self.offline)
    }

    // MARK: Oturum

    public func signIn(name: String?, password: String) async throws {
        try await checkServer()
        let answer = try await send("POST", ["session"], body: JSONEncoder().encode(Credentials(password: password, name: name)))
        // Yalnız şifre denetimi neden yazar. Nedeni olmayan 403 istek belirtecindendir; saklanan şifre onun yüzünden silinmez.
        if answer.status == 403, detail(answer) != nil {
            throw DiaryError(name == nil ? tr("Şifre yanlış.") : tr("Ad veya şifre yanlış ya da erişiminiz sona erdi."), .wrongPassword)
        }
        guard answer.status == 204 else { throw failure(answer) }
    }

    public func join(invite: String, password: String) async throws -> String {
        try await checkServer()
        let reply = try await send("POST", ["join"], body: JSONEncoder().encode(["code": invite, "password": password]),
                                   offline: tr("Yanıt alınamadı. Katılmış olabilirsiniz; adınız ve yeni şifrenizle giriş yapmayı deneyin."))
        if reply.status == 404 { throw DiaryError(Self.oldServer) }
        guard (200..<300).contains(reply.status) else { throw failure(reply) }
        guard let me = try await me() else { throw DiaryError(Self.unexpected) }
        return me.name
    }

    public func me() async throws -> Me? {
        let state = try await state()
        if state.personal, state.signedIn == false { throw DiaryError(tr("Oturum kapandı. Yeniden giriş yapın."), .signedOut) }
        return state.me
    }

    public func signOut() async throws {
        defer { cookies.clear() }
        _ = try await send("DELETE", ["session"])
    }

    public func day(_ day: String) async throws -> DayView {
        let reply = try await send("GET", ["days", day])
        guard reply.status == 200 else { throw failure(reply) }
        return try decode(reply.body)
    }

    public func saveEntry(id: String, _ entry: Entry) async throws { try await put(["entries", id], entry) }
    public func deleteEntry(id: String) async throws { try await delete(["entries", id]) }

    public func care() async throws -> CareView {
        let reply = try await send("GET", ["care"])
        guard reply.status == 200 else { throw failure(reply) }
        return try decode(reply.body)
    }

    public func saveCare(id: String, _ record: CareRecord) async throws { try await put(["care", "records", id], record) }
    public func deleteCare(id: String) async throws { try await delete(["care", "records", id]) }
    public func saveCard(_ card: CareCard) async throws { try await put(["care", "card"], card) }

    public func checkExercise(_ check: ExerciseCheck) async throws -> CareAdvice {
        let reply = try await send("POST", ["care", "exercise-check"], body: JSONEncoder().encode(check))
        guard reply.status == 200 else { throw failure(reply) }
        return try decode(reply.body)
    }

    public func moveSupply(id: String, _ move: SupplyMove) async throws {
        let unsure = tr("Taşındığı doğrulanamadı. Yeniden Taşı'ya basın; adet iki kez taşınmaz.")
        let reply = try await send("POST", ["care", "supplies", id, "move"], body: JSONEncoder().encode(move), offline: unsure)
        guard reply.status == 204 else { throw failure(reply, unsure, detailed: { tr("Taşınmadı: {0}.", $0) }) }
    }

    public func sleep(days: Int) async throws -> SleepReport { try await get(["sleep-report", String(days)]) }
    public func news() async throws -> NewsView { try await get(["news"]) }
    public func visit(days: Int) async throws -> VisitSummary { try await get(["visit-summary", String(days)]) }
    public func saveSleepHours(_ hours: SleepHours) async throws { try await put(["sleep-hours"], hours) }

    // MARK: Haberler

    public func attention() async throws -> AttentionView { try await get(["attention"]) }
    public func tell(_ kind: AttentionKind) async throws {
        _ = try await ask("PUT", ["attention"], body: JSONEncoder().encode(AttentionInput(kind: kind)), failed: tr("Haber verildiği doğrulanamadı. Yeniden deneyin."))
    }
    public func withdrawAttention() async throws { try await delete(["attention"]) }

    // MARK: Bakım devri ve paylaşım

    public func tasks() async throws -> TasksView { try await get(["tasks"]) }
    public func createTask(id: String, _ task: TaskInput) async throws { try await put(["tasks", id], task) }
    public func readTask(id: String) async throws { _ = try await ask("PUT", ["tasks", id, "read"], failed: Self.unexpected) }
    public func act(task: String, request: String, _ action: TaskAction) async throws {
        _ = try await ask("PUT", ["tasks", task, "actions", request], body: JSONEncoder().encode(action),
                          failed: tr("Yanıt alınamadı; işlem kaydedilmiş olabilir. Yeniden basın, ikinci işlem oluşmaz."))
    }

    public func members() async throws -> MembersView { try await get(["members"]) }
    public func previewMember(_ input: MemberInput) async throws -> AccessPreview {
        try decode(await ask("POST", ["members", "preview"], body: JSONEncoder().encode(input), failed: tr("Önizleme alınamadı. Yeniden deneyin.")))
    }
    public func saveMember(id: String, _ input: MemberInput) async throws { try await put(["members", id], input) }
    public func inviteMember(id: String) async throws -> Invite {
        try decode(await ask("POST", ["members", id, "invite"], failed: tr("Kod alınamadı. Yeniden deneyin.")))
    }
    public func withdrawMember(id: String) async throws {
        _ = try await ask("DELETE", ["members", id], failed: tr("Bitirildiği doğrulanamadı, erişim sürüyor olabilir. Yeniden deneyin."))
    }
    public func nameOwner(_ name: String) async throws { try await put(["members", "owner"], ["name": name]) }
    public func accessHistory() async throws -> AccessHistory { try await get(["members", "log"]) }

    private func get<Value: Decodable>(_ path: [String]) async throws -> Value {
        let reply = try await send("GET", path)
        // Yeni sürüm telefonun eski sunucuya bağlanması.
        if reply.status == 404 { throw DiaryError(Self.oldServer) }
        guard reply.status == 200 else { throw failure(reply) }
        return try decode(reply.body)
    }

    /// Hesap ve görev istekleri; yanıtın gövdesini döndürür.
    private func ask(_ method: String, _ path: [String], body: Data? = nil, failed: String) async throws -> Data {
        let reply = try await send(method, path, body: body, offline: failed)
        guard (200..<300).contains(reply.status) else { throw failure(reply, failed) }
        return reply.body
    }

    public func appointments() async throws -> AppointmentsView? {
        let reply = try await send("GET", ["appointments"])
        // Bu bölümü bilmeyen eski sunucuda bölüm kapalıdır.
        if reply.status == 404 { return nil }
        guard reply.status == 200 else { throw failure(reply) }
        return (try decode(reply.body) as AppointmentsReply).view
    }

    public func professionals(visit: String) async throws -> [Professional] {
        let reply = try await send("GET", ["appointments", "professionals"], query: [URLQueryItem(name: "type", value: visit)])
        guard reply.status == 200 else { throw failure(reply) }
        return try decode(reply.body)
    }

    public func previewSharing(_ sharing: SharingInput) async throws -> SharedRecords {
        try decode(await ask("POST", ["appointments", "preview"], body: JSONEncoder().encode(sharing), failed: tr("Yüklenemedi. Yeniden deneyin.")))
    }

    public func book(id: String, _ booking: Booking) async throws {
        try await change("PUT", ["appointments", id], JSONEncoder().encode(booking), tr("Randevunun alındığı doğrulanamadı. Yeniden basın; ikinci randevu oluşmaz.")) { tr("Randevu alınmadı: {0}.", $0) }
    }

    public func cancelAppointment(id: String) async throws {
        try await change("DELETE", ["appointments", id], nil, tr("İptal edildiği doğrulanamadı. Yeniden deneyin.")) { tr("İptal edilmedi: {0}.", $0) }
    }

    public func share(id: String, _ sharing: SharingInput) async throws {
        try await change("PUT", ["appointments", id, "sharing"], JSONEncoder().encode(sharing), tr("Paylaşımın değiştiği doğrulanamadı. Yeniden deneyin.")) { tr("Paylaşım değişmedi: {0}.", $0) }
    }

    public func stopSharing(id: String) async throws {
        try await change("DELETE", ["appointments", id, "sharing"], nil, tr("Paylaşımın durduğu doğrulanamadı, uzman kayıtları görüyor olabilir. Yeniden deneyin.")) { "\($0)." }
    }

    public func sharedRecords(id: String) async throws -> SharedRecords { try await get(["appointments", id, "shared"]) }

    public func joinCall(id: String) async throws -> CallPage {
        let call: VideoCall = try decode(await ask("POST", ["appointments", id, "join"], failed: tr("Görüşmeye katılınamadı. Yeniden deneyin.")))
        return CallPage(address: baseURL.appending(path: "gorusme.html"), call: call, code: code)
    }

    private func change(_ method: String, _ path: [String], _ body: Data?, _ unsure: String, _ detailed: (String) -> String) async throws {
        let reply = try await send(method, path, body: body, offline: unsure)
        guard (200..<300).contains(reply.status) else { throw failure(reply, unsure, detailed: detailed) }
    }

    public func health() async throws -> HealthView {
        let reply = try await send("GET", ["health"])
        if reply.status == 404 { throw DiaryError(tr("Bilgisayardaki sunucu eski sürüm; belgeler ve sağlık verileri için güncelleyin.")) }
        guard reply.status == 200 else { throw failure(reply) }
        return try decode(reply.body)
    }

    public func saveDocument(id: String, _ document: DocumentInput) async throws { try await put(["health", "documents", id], document) }
    public func deleteDocument(id: String) async throws { try await delete(["health", "documents", id]) }

    public func saveFile(document: String, _ file: NewFile) async throws {
        let unsure = tr("Belge kaydedildi ama dosyanın yüklendiği doğrulanamadı. Yeniden Kaydet'e basın.")
        let reply = try await send("PUT", ["health", "documents", document, "files", file.id], body: file.data, type: file.type, offline: unsure, timeout: 60)
        guard reply.status == 204 else { throw failure(reply, unsure, detailed: { tr("Belge kaydedildi, dosya yüklenemedi: {0}.", $0) }) }
    }

    public func file(document: String, id: String) async throws -> Data {
        let failed = tr("Dosya açılamadı. Yeniden deneyin.")
        let reply = try await send("GET", ["health", "documents", document, "files", id], offline: failed, timeout: 60)
        guard reply.status == 200 else { throw failure(reply, failed) }
        return reply.body
    }

    public func deleteFile(document: String, id: String) async throws { try await delete(["health", "documents", document, "files", id]) }
    public func saveMeasure(id: String, _ measure: MeasureInput) async throws { try await put(["health", "measures", id], measure) }
    public func deleteMeasure(id: String) async throws { try await delete(["health", "measures", id]) }

    public func importHealth(_ data: HealthImport) async throws {
        let unsure = tr("Aktarıldığı doğrulanamadı. Yeniden deneyin; değerler iki kez eklenmez.")
        let reply = try await send("PUT", ["health", "imports"], body: JSONEncoder().encode(data), offline: unsure)
        guard reply.status == 204 else { throw failure(reply, unsure, detailed: { tr("Aktarılmadı: {0}.", $0) }) }
    }

    public func deleteImported(source: String) async throws {
        try await delete(["health", "imports"], query: [URLQueryItem(name: "source", value: source)])
    }

    private func put(_ path: [String], _ value: some Encodable) async throws {
        let unsure = tr("Kaydedildiği doğrulanamadı. Yeniden Kaydet'e basın; kayıt iki kez eklenmez.")
        let reply = try await send("PUT", path, body: JSONEncoder().encode(value), offline: unsure)
        guard reply.status == 204 else { throw failure(reply, unsure, detailed: { tr("Kaydedilmedi: {0}.", $0) }) }
    }

    private func delete(_ path: [String], query: [URLQueryItem] = []) async throws {
        let unsure = tr("Silindiği doğrulanamadı. Yeniden deneyin.")
        let reply = try await send("DELETE", path, query: query, offline: unsure)
        guard reply.status == 204 else { throw failure(reply, unsure, detailed: { tr("Silinmedi: {0}.", $0) }) }
    }

    public func setSeparate(id: String, otherId: String, separate: Bool) async throws {
        let reply = try await send(separate ? "PUT" : "DELETE", ["insulin", id, "separate-from", otherId])
        guard reply.status == 204 else { throw failure(reply) }
    }

    public func saveGlucose(_ glucose: GlucoseUpload) async throws {
        let reply = try await send("PUT", ["glucose"], body: JSONEncoder().encode(glucose))
        guard reply.status == 204 else { throw failure(reply, detailed: { tr("Ölçümler kaydedilmedi: {0}.", $0) }) }
    }

    public func savePumpEvents(_ events: PumpEvents) async throws {
        let reply = try await send("PUT", ["pump-events"], body: JSONEncoder().encode(events))
        guard reply.status == 204 else { throw failure(reply, detailed: { tr("İnsülin kayıtları günlüğe aktarılamadı: {0}.", $0) }) }
    }

    public func report(days: Int) async throws -> Report {
        let reply = try await send("GET", ["reports", String(days)])
        guard reply.status == 200 else { throw failure(reply) }
        return try decode(reply.body)
    }

    public func meals(days: Int) async throws -> MealOutcomes {
        let reply = try await send("GET", ["meals", String(days)])
        guard reply.status == 200 else { throw failure(reply) }
        return try decode(reply.body)
    }

    public func frequentMeals() async throws -> [FrequentMeal] {
        let reply = try await send("GET", ["frequent-meals"])
        guard reply.status == 200 else { throw failure(reply) }
        return try decode(reply.body)
    }

    public func saveTarget(_ target: Target) async throws {
        let reply = try await send("PUT", ["target"], body: JSONEncoder().encode(target))
        guard reply.status == 204 else { throw failure(reply, detailed: { tr("Kaydedilmedi: {0}.", $0) }) }
    }

    public func doseSettings() async throws -> DoseSettings? {
        let reply = try await send("GET", ["dose-settings"])
        if reply.status == 204 { return nil }
        guard reply.status == 200 else { throw failure(reply) }
        return try decode(reply.body) as DoseSettings
    }

    public func saveDoseSettings(_ settings: DoseSettings) async throws {
        let reply = try await send("PUT", ["dose-settings"], body: JSONEncoder().encode(settings))
        guard reply.status == 204 else { throw failure(reply, detailed: { tr("Kaydedilmedi: {0}.", $0) }) }
    }

    public func doseEstimate() async throws -> DoseEstimate {
        let reply = try await send("GET", ["dose-estimate"])
        guard reply.status == 200 else { throw failure(reply) }
        return try decode(reply.body)
    }

    public func applyEstimate(_ changes: DoseChanges) async throws -> DoseSettings {
        let reply = try await send("PUT", ["dose-estimate", "applied"], body: JSONEncoder().encode(changes))
        guard reply.status == 200 else { throw failure(reply, detailed: { tr("Uygulanmadı: {0}.", $0) }) }
        return try decode(reply.body)
    }

    public func ai() async throws -> AiView {
        let reply = try await send("GET", ["ai"])
        guard reply.status == 200 else { throw failure(reply) }
        return try decode(reply.body)
    }

    public func saveAi(on: Bool) async throws -> AiView {
        let failed = tr("Yapay zeka ayarı değiştirilemedi. Yeniden deneyin.")
        let reply = try await send("PUT", ["ai"], body: JSONEncoder().encode(AiChoice(on: on)), offline: failed)
        guard reply.status == 200 else { throw failure(reply, failed) }
        return try decode(reply.body)
    }

    public func askAiNow(again: Bool) async throws -> AiAnswer { try await comment(["now", "ai"], again) }
    public func askAiEstimate(again: Bool) async throws -> AiAnswer { try await comment(["dose-estimate", "ai"], again) }

    private func comment(_ path: [String], _ again: Bool) async throws -> AiAnswer {
        // Sunucu servisi 45 saniye bekler.
        let reply = try await send("POST", path, query: again ? [URLQueryItem(name: "again", value: "true")] : [], timeout: 60)
        guard reply.status == 200 else { throw failure(reply) }
        return try decode(reply.body)
    }

    public func restoreRatios() async throws -> DoseSettings {
        let reply = try await send("DELETE", ["dose-estimate", "applied"])
        guard reply.status == 200 else { throw failure(reply, detailed: { tr("Geri alınmadı: {0}.", $0) }) }
        return try decode(reply.body)
    }

    public func now(_ question: NowQuestion) async throws -> NowAdvice {
        let reply = try await send("POST", ["now"], body: JSONEncoder().encode(question))
        guard reply.status == 200 else { throw failure(reply) }
        return try decode(reply.body)
    }

    public func foods() async throws -> FoodTable {
        let reply = try await send("GET", ["foods"])
        // Yeni sürüm telefonun eski sunucuya bağlanması.
        if reply.status == 404 { throw DiaryError(tr("Bilgisayardaki sunucu eski sürüm; karbonhidrat tahmini için güncelleyin.")) }
        guard reply.status == 200 else { throw failure(reply) }
        return try decode(reply.body)
    }

    public func saveFood(id: String, _ food: OwnFood) async throws { try await put(["foods", id], food) }
    public func deleteFood(id: String) async throws { try await delete(["foods", id]) }

    public func readPhoto(_ jpeg: Data) async throws -> PhotoResult {
        let failed = tr("Fotoğraf incelenemedi. Yeniden deneyin veya yiyecekleri listeden seçin.")
        // Gerçek servis bir dakikadan uzun sürebilir.
        let reply = try await send("POST", ["meal-photo"], body: jpeg, type: "image/jpeg", offline: failed, timeout: 130)
        guard reply.status == 200 else { throw failure(reply, failed) }
        return try decode(reply.body)
    }

    private static var oldServer: String { tr("Bilgisayardaki sunucu eski sürüm; bu bölüm için güncelleyin.") }
    private static var unexpected: String { tr("Sunucu beklenmeyen bir yanıt verdi.") }
    private static var offline: String { tr("Sunucuya ulaşılamadı. Bilgisayarda sunucunun çalıştığını, telefonun aynı ağa bağlı olduğunu ve telefonun Ayarlar bölümünde Bakım Günlüğü için Yerel Ağ izninin açık olduğunu kontrol edin.") }
    private static var cloudOffline: String { tr("Sunucuya ulaşılamadı. Adresi ve internet bağlantınızı kontrol edin.") }
    private static var wrongServer: String { tr("Güvenlik kodu bu adresteki sunucuyla uyuşmuyor. Şifreniz gönderilmedi. Adresi ve kodu bilgisayarda yazan ile karşılaştırın.") }

    private static var unknownServer: String { tr("Bu adresteki sunucunun kimliği doğrulanamadı. Şifreniz gönderilmedi. Evdeki bilgisayara bağlanıyorsanız güvenlik kodunu da yazın.") }

    static func unreachable(_ error: URLError.Code?, code: String?, offline: String) -> String {
        switch error {
        // İsteği biz iptal etmediysek bağlantıyı OnlyThisServer reddetmiştir.
        case .cancelled: wrongServer
        case .serverCertificateUntrusted, .serverCertificateHasUnknownRoot, .serverCertificateHasBadDate, .serverCertificateNotYetValid:
            unknownServer
        default: code == nil && offline == Self.offline ? cloudOffline : offline
        }
    }

    func failure(_ reply: (status: Int, body: Data), _ message: String = unexpected, detailed: (String) -> String = { "\($0)." }) -> DiaryError {
        if reply.status == 401 { return DiaryError(tr("Oturum kapandı. Yeniden giriş yapın."), .signedOut) }
        return DiaryError(detail(reply).map(detailed) ?? message)
    }

    private func detail(_ reply: (status: Int, body: Data)) -> String? {
        reply.status < 500 ? (try? JSONDecoder().decode(Problem.self, from: reply.body))?.detail : nil
    }

    func decode<Value: Decodable>(_ body: Data) throws -> Value {
        do { return try JSONDecoder().decode(Value.self, from: body) } catch { throw DiaryError(Self.unexpected) }
    }

    func send(_ method: String, _ path: [String], query: [URLQueryItem] = [], body: Data? = nil, type: String = "application/json",
              offline: String = offline, timeout: TimeInterval = 10) async throws -> (status: Int, body: Data) {
        let reply = try await sendOnce(method, path, query, body, type, offline, timeout)
        // Belirteç henüz yoksa sunucu isteği işlemeden reddeder ve yanıtla birlikte verir.
        guard method != "GET", reply.status == 403, detail(reply) == nil else { return reply }
        return try await sendOnce(method, path, query, body, type, offline, timeout)
    }

    private func sendOnce(_ method: String, _ path: [String], _ query: [URLQueryItem], _ body: Data?, _ type: String,
                          _ offline: String, _ timeout: TimeInterval) async throws -> (status: Int, body: Data) {
        var url = path.reduce(baseURL.appending(path: "api/v1")) { $0.appending(component: $1) }
        if !query.isEmpty { url.append(queryItems: query) }
        var request = URLRequest(url: url, timeoutInterval: timeout)
        request.httpMethod = method
        if let language = Language.header { request.setValue(language, forHTTPHeaderField: "App-Language") }
        // Günlüğü oturum değil istek söyler; kayıt öteki çocuğun günlüğüne gitmesin.
        if let diary { request.setValue(diary, forHTTPHeaderField: "Diary-Id") }
        // Aynı anda gelen başka yanıt belirteci değiştirebilir. Çerez ve başlık aynı okumadan yazılır; URLSession eklerse uyuşmayabilir.
        let sent = cookies.values
        request.httpShouldHandleCookies = false
        if !sent.isEmpty { request.setValue(sent.map { "\($0)=\($1)" }.joined(separator: "; "), forHTTPHeaderField: "Cookie") }
        if let token = sent["XSRF-TOKEN"]?.removingPercentEncoding {
            request.setValue(token, forHTTPHeaderField: "X-XSRF-TOKEN")
        }
        if let body {
            request.setValue(type, forHTTPHeaderField: "Content-Type")
            request.httpBody = body
        }
        do {
            let (data, response) = try await session.data(for: request)
            guard let response = response as? HTTPURLResponse else { return (0, data) }
            cookies.keep(HTTPCookie.cookies(withResponseHeaderFields: response.allHeaderFields as? [String: String] ?? [:], for: url))
            return (response.statusCode, data)
        } catch {
            try Task.checkCancellation()
            throw DiaryError(Self.unreachable((error as? URLError)?.code, code: code, offline: offline))
        }
    }
}

private final class LastConsent: @unchecked Sendable {
    private let lock = NSLock()
    private var stored: ConsentInfo?

    var value: ConsentInfo? {
        get { lock.withLock { stored } }
        set { lock.withLock { stored = newValue } }
    }
}

/// Tek sunucunun çerezleri; aynı hesabın bütün günlükleri paylaşır, yalnız bellektedir. İstekler aynı anda gidebildiği için kilitlidir.
private final class CookieJar: @unchecked Sendable {
    private let lock = NSLock()
    private var stored: [String: String] = [:]

    var values: [String: String] { lock.withLock { stored } }
    func keep(_ cookies: [HTTPCookie]) { lock.withLock { cookies.forEach { stored[$0.name] = $0.value.isEmpty ? nil : $0.value } } }
    func clear() { lock.withLock { stored = [:] } }
}

/// Sunucunun sertifikasını bir sertifika kuruluşu değil, kullanıcının bilgisayardan okuyup yazdığı kod tanıtır.
/// Bilgisayarın adresi değişebilir; bu yüzden sertifikadaki ada bakılmaz.
private final class OnlyThisServer: NSObject, URLSessionTaskDelegate {
    private let code: String?

    init(code: String?) { self.code = code }

    #if canImport(Security)
    func urlSession(_ session: URLSession, didReceive challenge: URLAuthenticationChallenge,
                    completionHandler: @escaping @Sendable (URLSession.AuthChallengeDisposition, URLCredential?) -> Void) {
        guard let code else { return completionHandler(.performDefaultHandling, nil) }
        guard let trust = challenge.protectionSpace.serverTrust,
              let certificate = (SecTrustCopyCertificateChain(trust) as? [SecCertificate])?.first,
              serverCode(SecCertificateCopyData(certificate) as Data) == code else {
            return completionHandler(.cancelAuthenticationChallenge, nil)
        }
        completionHandler(.useCredential, URLCredential(trust: trust))
    }
    #endif

    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping @Sendable (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}

private let codeLetters = Array("ABCDEFGHIJKLMNOPQRSTUVWXYZ234567")

/// Sertifikanın SHA-256 özetinin ilk 80 biti; arka uçtaki PhoneConnection aynı hesabı yapar.
func serverCode(_ certificate: Data) -> String {
    let bits = SHA256.hash(data: certificate).prefix(10).flatMap { byte in (0..<8).map { Int(byte >> (7 - $0)) & 1 } }
    return String(stride(from: 0, to: 80, by: 5).map { start in codeLetters[bits[start..<start + 5].reduce(0) { $0 * 2 + $1 }] })
}
