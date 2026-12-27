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
    private let day: DayModel
    private let question: @Sendable (any Diary) async throws -> AiAnswer

    public init(day: DayModel, question: @escaping @Sendable (any Diary) async throws -> AiAnswer) {
        self.day = day
        self.question = question
    }

    /// Ölçüm veya kayıtlar yorumdan sonra değişti.
    public var stale: Bool {
        guard let latest else { return false }
        return about != state || (latest.basis != nil && latest.basis != basis)
    }
    public var answer: AiAnswer? { stale ? nil : latest }
    public var mayAskAgain: Bool { view?.on == true && !busy && !never && (stale || answer?.retry == true) }

    /// Düşük şekerde açma önerisi gösterilmez.
    public func visible(quiet: Bool = false) -> Bool {
        guard let view, view.service != "none" else { return false }
        return view.on || (view.mayChange && !quiet)
    }

    /// Eski sunucuda bu adres yoktur; bölüm görünmez, ekran bugünkü gibi çalışır.
    public func load() async {
        view = try? await day.request { try await $0.ai() }
        askOnce()
    }

    /// `never`: bu durumda yapay zekaya sorulmaz. `state`: yorumun ait olduğu durum; henüz yoksa nil. Değişince yorum kalkar, ücretli olduğu için kendiliğinden yeniden istenmez.
    public func update(state: String?, basis: String? = nil, never: Bool = false) {
        (self.state, self.basis, self.never) = (state, basis, never)
        askOnce()
    }

    private func askOnce() {
        if view?.on == true, state != nil, !asked { ask() }
    }

    public func ask() {
        asked = true
        busy = true
        latest = nil
        task?.cancel()
        let now = state, question = question
        task = Task {
            let failed = AiAnswer(by: "rules", test: false, note: tr("Yapay zekaya ulaşılamadı. Ekrandaki sonuç uygulamanın kendi hesabıdır."),
                                  summary: nil, points: [], proposals: [], retry: true, basis: nil)
            let answer = (try? await day.request(question)) ?? failed
            guard !Task.isCancelled else { return }
            about = now
            latest = answer
            busy = false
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
