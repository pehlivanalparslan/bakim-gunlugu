import Foundation
import Observation

/// Loop/Trio kurulum yardımcısı. Her çağrı yeni durumu döndürür.
public protocol LoopSetupDiary: Sendable {
    func loopSetup() async throws -> LoopSetup
    func saveLoopSetup(_ input: LoopSetupInput) async throws -> LoopSetup
    /// Sonuçları GitHub'ın herkese açık sayfasından okur.
    func checkLoopSetup() async throws -> LoopSetup
    func deleteLoopSetup() async throws
}

public struct LoopChoice: Decodable, Equatable, Sendable { public let code: String, name: String, about: String }
public struct LoopDevice: Decodable, Equatable, Sendable { public let name: String, loop: String, trio: String, note: String }
public struct LoopDevices: Decodable, Equatable, Sendable { public let title: String, items: [LoopDevice] }
public struct LoopLink: Decodable, Equatable, Sendable { public let name: String, url: String }

/// status: done, next, open, running veya failed. by: github veya self.
public struct LoopStep: Decodable, Equatable, Sendable {
    public let code: String, title: String, lines: [String], links: [LoopLink], status: String
    public let by: String?, message: String?

    public var statusText: String? {
        switch status {
        case "done": by == "github" ? tr("Tamam, GitHub'da görüldü") : tr("Tamam, siz işaretlediniz")
        case "next": tr("Sıradaki")
        case "running": tr("Çalışıyor")
        case "failed": tr("Düzeltilmeli")
        default: nil
        }
    }

    /// Ekran açılınca yazıları görünen adım.
    public var needsLook: Bool { ["next", "failed", "running"].contains(status) }
}

public struct LoopBuild: Decodable, Equatable, Sendable {
    public let builtOn: String, expiresOn: String, daysLeft: Int, status: String, by: String

    public var urgent: Bool { status != "ok" }
    public var text: String {
        status == "expired" ? tr("Derlemenin süresi {0} günü doldu. Yeniden derleyip kurun.", formatDayMonth(expiresOn))
            : tr("Derleme {0} gününe kadar açılır, {1} gün kaldı.", formatDayMonth(expiresOn), daysLeft)
    }
}

public struct LoopSetupInput: Encodable, Equatable, Sendable {
    public var accepted: Bool
    public var app: String?
    public var github: String?
    public var done: [String]
    public var builtOn: String?

    public init(accepted: Bool, app: String? = nil, github: String? = nil, done: [String] = [], builtOn: String? = nil) {
        (self.accepted, self.app, self.github, self.done, self.builtOn) = (accepted, app, github, done, builtOn)
    }
}

/// contract/openapi.yaml, LoopView. Metinler, adımlar ve süre kuralı sunucudadır.
public struct LoopSetup: Decodable, Equatable, Sendable {
    public let warnings: [String], accepted: Bool, apps: [LoopChoice], devices: [LoopDevices]
    public let app: String?, github: String?, done: [String], steps: [LoopStep]
    public let checkedAt: String?, build: LoopBuild?, builtOn: String?, note: String

    public var name: String? { apps.first { $0.code == app }?.name }
    public var progress: String { tr("{0}/{1} adım tamam", steps.count { $0.status == "done" }, steps.count) }
    public var input: LoopSetupInput { LoopSetupInput(accepted: accepted, app: app, github: github, done: done, builtOn: builtOn) }

    /// Uygulama değişince yalnız ikisinde de ortak olan hesaplar işaretli kalır.
    public func choosing(_ code: String) -> LoopSetupInput {
        LoopSetupInput(accepted: accepted, app: code, github: github, done: done.filter { ["apple", "github"].contains($0) })
    }

    public func marking(_ code: String) -> LoopSetupInput {
        var next = input
        next.done = done.contains(code) ? done.filter { $0 != code } : done + [code]
        return next
    }

    public func built(on day: String?) -> LoopSetupInput {
        var next = input
        next.builtOn = day
        return next
    }
}

/// Kişinin kendi hesaplarıyla kurmasına eşlik eder; derlemez, imzalamaz, anahtar istemez. Yalnız günlük sahibine açıktır.
@MainActor @Observable
public final class LoopSetupModel {
    public let day: DayModel
    public private(set) var opened = false
    public private(set) var busy = false
    public private(set) var message: String?
    private var loaded: (who: String?, view: LoopSetup)?

    public init(day: DayModel) { self.day = day }

    /// Başka günlükten okunan durum gösterilmez.
    public var view: LoopSetup? { loaded.flatMap { $0.who == day.who ? $0.view : nil } }

    public func open() { opened = true }
    public func leave() { (opened, message) = (false, nil) }

    public func load() async { await run([{ try await $0.loopSetup() }]) }
    public func save(_ input: LoopSetupInput) async { await run([{ try await $0.saveLoopSetup(input) }]) }
    public func check(github: String) async {
        guard var input = view?.input else { return }
        input.github = github.trimmingCharacters(in: .whitespaces)
        await run([{ [input] in try await $0.saveLoopSetup(input) }, { try await $0.checkLoopSetup() }])
    }
    public func delete() async {
        await run([{
            try await $0.deleteLoopSetup()
            return try await $0.loopSetup()
        }])
    }

    /// Adımlardan biri düşerse önceki yanıt ekranda kalır.
    private func run(_ steps: [@Sendable (any Diary) async throws -> LoopSetup]) async {
        guard !busy else { return }
        (busy, message) = (true, nil)
        defer { busy = false }
        let who = day.who
        do {
            for step in steps {
                // Arada başka günlük açıldıysa kalanı ona gitmez.
                guard who == day.who else { return }
                let view = try await day.request(step)
                guard who == day.who else { return }
                loaded = (who, view)
            }
        } catch let error as DiaryError {
            guard who == day.who else { return }
            // Giriş Bakım sekmesinde istenir.
            if error.problem == .other { message = error.message } else { opened = false }
        } catch {}
    }
}
