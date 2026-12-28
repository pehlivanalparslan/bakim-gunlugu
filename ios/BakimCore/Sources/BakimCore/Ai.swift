import Foundation
import Observation

/// `service` none ise sunucuda yapay zeka bağlı değildir. `consent`: açmadan önce gösterilen bilgi.
public struct AiView: Decodable, Equatable, Sendable {
    public let service: String
    public let on: Bool
    public let mayChange: Bool
    public let consent: [String]
}

struct AiChoice: Encodable { let on: Bool }

/// `by` "ai" değilse yorum yoktur, nedeni `note` içindedir. `basis` öneridekiyle aynı değilse yorum eskimiştir.
public struct AiAnswer: Decodable, Equatable, Sendable {
    /// Kişi seçip uygulamadıkça ayar değişmez.
    public struct Proposal: Decodable, Equatable, Sendable {
        public let id: String
        public let from: Double
        public let to: Double
        public let reason: String
    }

    public let by: String
    public let test: Bool
    public let note: String?
    public let summary: String?
    public let points: [String]
    public let proposals: [Proposal]
    /// Aynı durum için yeniden sormak sonuç verebilir.
    public let retry: Bool
    public let basis: String?

    public var written: Bool { by == "ai" }
}

/// İsteğe bağlı yapay zeka yorumu. Ekranın kendi sonucu bunu beklemez.
@MainActor @Observable
public final class AiModel {
    public private(set) var view: AiView?
    public private(set) var busy = false
    public private(set) var error: String?
    private var latest: AiAnswer?
    private var about: String?
    private var state: String?
    private var basis: String?
    private var never = false
    private var asked = false
    private(set) var task: Task<Void, Never>?
    /// Her sorudan önce çağrılır.
    var asking: (() -> Void)?
    private let day: DayModel
    private let question: @Sendable (any Diary, Bool) async throws -> AiAnswer

    public init(day: DayModel, question: @escaping @Sendable (any Diary, Bool) async throws -> AiAnswer) {
        self.day = day
        self.question = question
    }

    /// Ölçüm veya kayıtlar yorumdan sonra değişti.
    public var stale: Bool {
        guard let latest else { return false }
        return about != state || (latest.basis != nil && latest.basis != basis)
    }
    public var answer: AiAnswer? { stale ? nil : latest }
    public var mayAskAgain: Bool { !locked && view?.on == true && !busy && !never && (stale || answer.map { $0.written || $0.retry } == true) }

    public var plans: PlanModel { day.plans }
    /// Yorum günlüğün paketinde yok.
    public var locked: Bool { !day.plans.has(.ai) }
    /// Aylık hak varsa ekran açılınca kendiliğinden sorulmaz; hakkı ne zaman kullanacağını kişi seçer.
    public var quota: PlanQuota? { locked ? nil : day.plans.here?.comments }
    public var waits: Bool { quota != nil && view?.on == true && state != nil && !asked && !busy && !never }

    /// Düşük şekerde açma önerisi gösterilmez.
    public func visible(quiet: Bool = false) -> Bool {
        guard let view, view.service != "none" else { return false }
        if locked { return !quiet && (view.on || view.mayChange) }
        return view.on || (view.mayChange && !quiet)
    }

    /// Eski sunucuda bu adres yoktur; bölüm görünmez, ekran bugünkü gibi çalışır.
    public func load() async {
        await day.plans.loadOnce()
        view = try? await day.request { try await $0.ai() }
        askOnce()
    }

    /// `never`: bu durumda yapay zekaya sorulmaz. `state`: yorumun ait olduğu durum; henüz yoksa nil. Değişince yorum kalkar, ücretli olduğu için kendiliğinden yeniden istenmez.
    public func update(state: String?, basis: String? = nil, never: Bool = false) {
        (self.state, self.basis, self.never) = (state, basis, never)
        askOnce()
    }

    private func askOnce() {
        if view?.on == true, state != nil, !asked, !locked, quota == nil { ask(again: false) }
    }

    /// `again`: aynı kayıtlar için saklanan yorum yerine yenisi istenir.
    public func ask(again: Bool) {
        asking?()
        asked = true
        busy = true
        latest = nil
        task?.cancel()
        let now = state, question = question
        task = Task {
            let failed = AiAnswer(by: "rules", test: false, note: tr("Yapay zekaya ulaşılamadı. Ekrandaki sonuç uygulamanın kendi hesabıdır."),
                                  summary: nil, points: [], proposals: [], retry: true, basis: nil)
            let answer = (try? await day.request { try await question($0, again) }) ?? failed
            guard !Task.isCancelled else { return }
            about = now
            latest = answer
            busy = false
            if quota != nil { await day.plans.load() }
        }
    }

    public func turn(on: Bool) async {
        error = nil
        do {
            view = try await day.request { try await $0.saveAi(on: on) }
            task?.cancel()
            busy = false
            latest = nil
            asked = false
            askOnce()
        } catch {
            self.error = (error as? DiaryError)?.message ?? tr("Yapay zeka ayarı değiştirilemedi. Yeniden deneyin.")
        }
    }

    public func stop() { task?.cancel() }
}
