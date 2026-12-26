import Foundation
import Observation

// Şekeri izleyen kişilerin birbirine haberi. Şeker verildiği anlamına gelmez, kimsenin uyarısını susturmaz.
// Android'deki karşılığı: Attention.kt.

public enum AttentionKind: String, Codable, CaseIterable, Sendable {
    case handling, help

    public var label: String { self == .handling ? tr("Ben ilgileniyorum") : tr("Bakabilir misiniz?") }
}

public struct AttentionInput: Codable, Sendable { let kind: AttentionKind }

public struct AttentionView: Decodable, Equatable, Sendable {
    /// Yalnız en son haber vardır; `until` dolunca sunucu vermez.
    public struct Signal: Decodable, Equatable, Sendable {
        public let id: String
        public let kind: AttentionKind
        public let person: String
        public let mine: Bool
        public let at, until: String

        public var title: String {
            switch (mine, kind) {
            case (true, .handling): tr("İlgilendiğinizi haber verdiniz")
            case (true, .help): tr("Yardım istediniz")
            case (false, .handling): tr("{0} ilgileniyor", person)
            case (false, .help): tr("{0} bakmanızı istiyor", person)
            }
        }

        public var detail: String {
            let clock = formatClock(date(at))
            return kind == .handling ? tr("Saat {0}. Şeker verildiği anlamına gelmez; şekeri izlemeyi sürdürün.", clock)
                : tr("Saat {0}. Bakabilecekseniz \"Ben ilgileniyorum\" deyin.", clock)
        }
    }

    public let now: String
    public let signal: Signal?

    /// Başkasının, bu telefonda henüz gösterilmemiş haberi.
    public func news(seen: String?, now: Date) -> Signal? {
        signal.flatMap { !$0.mine && $0.id != seen && now < date($0.until) ? $0 : nil }
    }
}

/// Ekran açık değilken günlüğe kısa istek. Oturum sürdükçe yeniden girilmez; yanlış şifre bir kez denenir, sunucu girişi kilitlemesin.
@MainActor
public final class DiarySession {
    private let makeDiary: (DiaryLogin) -> any Diary
    private var current: (login: DiaryLogin, diary: any Diary)?
    private var rejected: DiaryLogin?

    public init(makeDiary: @escaping (DiaryLogin) -> any Diary = { $0.makeDiary() }) { self.makeDiary = makeDiary }

    public func ask<Value: Sendable>(_ login: DiaryLogin, _ action: @Sendable (any Diary) async throws -> Value) async throws -> Value {
        guard let password = login.password, login != rejected else { throw DiaryError(tr("Oturum kapandı. Yeniden giriş yapın."), .wrongPassword) }
        let diary = current?.login == login ? current!.diary : makeDiary(login)
        current = (login, diary)
        do {
            return try await action(diary)
        } catch let error as DiaryError where error.problem == .signedOut {
            do { try await diary.signIn(name: login.name, password: password) } catch let error as DiaryError {
                if error.problem == .wrongPassword { rejected = login }
                throw error
            }
            return try await action(diary)
        }
    }
}

/// Uygulama açıkken gösterilen son haber.
@MainActor @Observable
public final class AttentionModel {
    private let day: DayModel
    private var loaded: (who: String?, view: AttentionView)?
    public private(set) var busy = false
    public private(set) var problem: String?

    public init(day: DayModel) { self.day = day }

    /// Başka bağlantıdan okunan haber gösterilmez.
    public var signal: AttentionView.Signal? { loaded.flatMap { $0.who == day.who ? $0.view.signal : nil } }
    /// Örnek kipte haber verilecek kimse yoktur.
    public var possible: Bool { day.personal && !day.signedOut && day.may("glucose") }

    public func load() async {
        guard possible, !busy else { return }
        let who = day.who
        do {
            loaded = (who, try await day.request { try await $0.attention() })
            problem = nil
        } catch let error as DiaryError {
            guard !Task.isCancelled else { return }
            // Son haber güncel sanılmasın.
            loaded = nil
            if error.problem == .other { problem = error.message }
        } catch {}
    }

    public func tell(_ kind: AttentionKind) async { await change { try await $0.tell(kind) } }
    public func withdraw() async { await change { try await $0.withdrawAttention() } }

    private func change(_ action: @Sendable (any Diary) async throws -> Void) async {
        guard !busy else { return }
        busy = true
        var failure: String?
        do { try await day.request(action) } catch let error as DiaryError { failure = error.message } catch {}
        busy = false
        await load()
        if let failure { problem = failure }
    }
}
