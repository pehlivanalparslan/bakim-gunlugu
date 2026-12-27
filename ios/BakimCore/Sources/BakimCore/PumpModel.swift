import Foundation
import Observation

/// Bağlantı ekranının sorduğu ve değiştirdiği bağlantı: sensör veya pompa.
@MainActor
public protocol SourceConnection: AnyObject {
    var forPump: Bool { get }
    var login: SourceLogin? { get }
    /// Kişinin yazdığı ad.
    var name: String? { get }
    var error: SourceError? { get }
    /// Girişi kaynakta dener ve sonucunu yazar; hiçbir şey saklanmaz ve şu anki bağlantı değişmez.
    func check(_ login: SourceLogin) async throws -> String
    func rename(_ name: String?) async throws
    /// Giriş önce kaynakta denenir; yalnız kabul edilirse saklanır.
    func signIn(_ login: SourceLogin, name: String?) async throws
    func signOut() throws
}

/// İnsülin kaydı gösteren bağlantı: ayrı bağlanan pompa veya insülini de veren sensör kaynağı.
@MainActor
public protocol InsulinFeed: AnyObject {
    var login: SourceLogin? { get }
    var insulin: InsulinLog? { get }
    var insulinReadAt: Date? { get }
    /// Şeker okunurken insülin okunamayabilir; ayrı gösterilir.
    var insulinError: SourceError? { get }
}

/// Telefonun anahtar zinciri; testlerde bellektir.
public protocol SourceStore: Sendable {
    func load() -> SavedSource?
    func save(_ saved: SavedSource) throws
    func delete() throws
}

/// Sensörden ayrı bağlanan pompa. Yalnız insülin okunur; pompaya hiçbir şey gönderilmez. Bağlıyken insülin yalnız buradan
/// gösterilir ve günlüğe yazılır; sensörün kaynağındaki insülin kayıtları kullanılmaz.
@MainActor @Observable
public final class PumpModel: SourceConnection, InsulinFeed {
    /// Kayıt telefona yazılamadı.
    struct NotSaved: Error {}

    private static let day: TimeInterval = 86_400

    public private(set) var login: SourceLogin?
    public private(set) var name: String?
    public private(set) var insulin: InsulinLog?
    public private(set) var insulinReadAt: Date?
    public private(set) var insulinError: SourceError?
    /// Her bağlanma ve kesmede artar; aynı bilgilerle yeniden girişte de sorgulama baştan başlar.
    public private(set) var connection = 0
    public private(set) var client: (any InsulinSource)?
    /// Dozları kişisel günlüğe kaydetme seçimi ve aktarımın nerede kaldığı.
    public private(set) var export = ExportState()

    private let store: any SourceStore
    private let makeSource: @MainActor (SourceLogin) -> any GlucoseSource

    public var forPump: Bool { true }
    public var error: SourceError? { insulinError }
    /// Ekranda cihazın yanında yazan ad.
    public var title: String? { login.map { name ?? $0.vendor.title } }

    public init(store: any SourceStore, makeSource: @escaping @MainActor (SourceLogin) -> any GlucoseSource = { $0.makeSource() }) {
        self.store = store
        self.makeSource = makeSource
        if let saved = store.load(), let source = makeSource(saved.login) as? any InsulinSource {
            use(saved.login, source)
            name = saved.name
            insulinError = saved.rejected
            export = saved.export ?? ExportState()
        }
    }

    private func use(_ login: SourceLogin?, _ client: (any InsulinSource)?) {
        self.login = login
        self.client = client
        connection += 1
        name = nil
        insulin = nil
        insulinReadAt = nil
        insulinError = nil
        export = ExportState()
    }

    private func read(_ login: SourceLogin) async throws -> (any InsulinSource, InsulinLog) {
        guard let source = makeSource(login) as? any InsulinSource else { throw SourceError.serviceChanged }
        return (source, try await lastDay(source))
    }

    private func lastDay(_ source: any InsulinSource) async throws -> InsulinLog {
        let now = Date.now
        return try await source.insulin(from: now.addingTimeInterval(-Self.day), to: now)
    }

    public func check(_ login: SourceLogin) async throws -> String { pumpResult(try await read(login).1, login.vendor) }

    public func rename(_ name: String?) async throws {
        guard let login, change(login, { $0.name = name }) else { throw NotSaved() }
        self.name = name
    }

    public func signIn(_ login: SourceLogin, name: String?) async throws {
        let (source, first) = try await read(login)
        // Aynı hesaba yeniden girişte seçim korunur; başka hesabın dozları günlüğe kendiliğinden karışmaz.
        let same = self.login.map { ($0.vendor, $0.account) == (login.vendor, login.account) } ?? false
        let kept = same ? export : ExportState(choice: self.login == nil ? nil : false)
        var saved = SavedSource(login: login, export: kept)
        saved.name = name
        try store.save(saved)
        use(login, source)
        self.name = name
        export = kept
        insulin = first
        insulinReadAt = .now
    }

    public func signOut() throws {
        try store.delete()
        use(nil, nil)
    }

    /// Yalnız `login` hâlâ bağlıysa değiştirir. Saklanamazsa seçim değişmez.
    public func updateExport(_ login: SourceLogin, _ update: (inout ExportState) -> Void) {
        guard login == self.login else { return }
        var changed = export
        update(&changed)
        if change(login, { $0.export = changed }) { export = changed }
    }

    /// Yalnız kayıt hâlâ aynı girişe aitse değiştirir; silinen veya değişen girişi geri getirmez.
    @discardableResult
    private func change(_ login: SourceLogin, _ update: (inout SavedSource) -> Void) -> Bool {
        guard var saved = store.load(), saved.login == login else { return false }
        update(&saved)
        return (try? store.save(saved)) != nil
    }

    public func refresh() async {
        guard let client, let login else { return }
        do {
            let latest = try await lastDay(client)
            // Bu sırada bağlantı kesildiyse veya hesap değiştiyse eski hesabın kaydı gösterilmez.
            guard client === self.client, !Task.isCancelled else { return }
            // Elle yenileme başarılı olduysa giriş yeniden geçerlidir.
            if insulinError?.needsSignIn == true { change(login) { $0.rejected = nil } }
            insulin = latest
            insulinReadAt = .now
            insulinError = nil
        } catch let failure as SourceError {
            guard client === self.client, !Task.isCancelled else { return }
            insulinError = failure
            if failure.needsSignIn { change(login) { $0.rejected = failure } }
        } catch {}
    }

    /// Ekran açıkken çalışır. Giriş reddedildiyse kendiliğinden yeniden denenmez; hesap kilitlenmesin.
    public func poll() async {
        while !Task.isCancelled, client != nil, insulinError?.needsSignIn != true {
            await refresh()
            try? await Task.sleep(for: .seconds(300))
        }
    }
}
