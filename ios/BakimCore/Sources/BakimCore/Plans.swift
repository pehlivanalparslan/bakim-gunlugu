import Foundation
import Observation

// contract/openapi.yaml: paketler. Kapalı sunucuda `enabled` false gelir ve hiçbir ekran değişmez. Neye izin olduğuna sunucu karar verir.

/// Paketle açılan özelliklerin adları. Canlı şeker, uyarılar, elle kayıt ve doz hesabı burada yoktur; hiçbir pakete bağlı değildir.
public enum PlanFeature: String, Sendable { case ai, photo, tasks, designs }

public struct PlanQuota: Decodable, Equatable, Sendable {
    public let limit, left: Int
}

/// Açık günlüğün paketi; sahibininkidir.
public struct DiaryPlan: Decodable, Equatable, Sendable {
    public let enabled: Bool
    public let plan, name: String?
    /// Yeni sürüm sunucunun bilinmeyen özelliği okumayı bozmasın diye metindir.
    public let features: [String]?
    public let photos, comments: PlanQuota?
}

public struct PlanOffer: Decodable, Equatable, Sendable, Identifiable {
    public struct Feature: Decodable, Equatable, Sendable { public let code, name: String }

    public let plan, name: String
    public let features: [Feature]
    public let diaries: Int
    /// nil: sınırsız.
    public let caregivers: Int?
    public let photos, comments, documentMb: Int

    public var id: String { plan }

    public var lines: [String] {
        var lines = [diaries == 1 ? tr("Bir günlük") : tr("{0} günlüğe kadar", diaries),
                     caregivers.map { tr("Günlük başına en çok {0} bakım veren", $0) } ?? tr("Sınırsız bakım veren")]
        if comments > 0 { lines.append(tr("Ayda {0} yapay zeka yorumu", comments)) }
        if photos > 0 { lines.append(tr("Fotoğraftan ayda {0} karbonhidrat tahmini", photos)) }
        // Aylık hakkı olanlar yukarıda sayısıyla yazar.
        lines += features.filter { ![PlanFeature.ai.rawValue, PlanFeature.photo.rawValue].contains($0.code) }.map(\.name)
        return lines + [tr("Günlük başına {0} MB belge", documentMb)]
    }
}

/// Giren kişinin kendi paketi.
public struct AccountPlan: Decodable, Equatable, Sendable {
    public let enabled: Bool
    public let plan, name: String?
    public let trial: Bool?
    /// Süresizse yoktur.
    public let ends: String?
    public let trialAvailable: Bool?
    public let trialDays: Int?
    public let offers: [PlanOffer]?

    public var summary: String {
        [name, trial == true ? tr("deneme") : nil, ends.map { tr("{0} tarihine kadar", formatDateTime($0)) }].compactMap(\.self).joined(separator: ", ")
    }
}

/// Açık günlüğün ve hesabın paketi. Okunamadıysa ekran hiçbir şeyi kilitlemez; sınırı yine sunucu uygular.
@MainActor @Observable
public final class PlanModel {
    public private(set) var busy = false
    public private(set) var message: String?
    private var diary: (who: String?, plan: DiaryPlan)?
    private var account: (who: String?, plan: AccountPlan)?
    /// Paket yetmediği için reddedilen son isteğin ekranda yazan nedeni.
    private var refusal: String?
    @ObservationIgnored weak var day: DayModel?
    @ObservationIgnored private var order = Newest()

    init() {}

    public var here: DiaryPlan? { diary.flatMap { $0.who == day?.who && $0.plan.enabled ? $0.plan : nil } }
    public var mine: AccountPlan? { account.flatMap { $0.who == day?.who && $0.plan.enabled ? $0.plan : nil } }
    public var person: String? { day?.person }
    /// Açık günlük giren kişinin değilse kendi paketi orada geçmez.
    public var ownsDiary: Bool { day?.owner == true }

    public func has(_ feature: PlanFeature) -> Bool { here.map { $0.features?.contains(feature.rawValue) == true } ?? true }

    /// Görünüm telefonundur: günlük sahibinin paketi de kişinin kendi paketi de açar.
    public var hasDesigns: Bool {
        has(.designs) || mine?.offers?.first { $0.plan == mine?.plan }?.features.contains { $0.code == PlanFeature.designs.rawValue } == true
    }

    /// Özelliğin hangi pakette olduğu.
    public func about(_ feature: PlanFeature) -> String {
        for offer in mine?.offers ?? [] {
            if let found = offer.features.first(where: { $0.code == feature.rawValue }) {
                return tr("{0} {1} paketindedir. Bugüne kadarki kayıtlarınız durur", found.name, offer.name) + "."
            }
        }
        return tr("Bu özellik bu günlüğün paketinde yok.")
    }

    /// Ekrandaki hata paket yetmediği için mi çıktı; öyleyse yanında paketler önerilir.
    public func refused(_ message: String?) -> Bool { message != nil && message == refusal }

    func note(_ error: DiaryError) { if error.plan != nil { refusal = error.message } }

    /// Eski sunucuda bu adresler yoktur; uygulama bugünkü gibi çalışır.
    public func load() async {
        guard let day, day.login?.many == true, !day.signedOut else { return }
        let who = day.who, turn = order.start()
        let opened = day.login?.diary == nil ? nil : try? await day.ask { try await $0.plan() }
        let own = try? await day.ask { try await $0.accountPlan() }
        guard who == day.who, !Task.isCancelled, order.accept(turn) else { return }
        if let opened { diary = (who, opened) }
        if let own { account = (who, own) }
    }

    func loadOnce() async { if diary == nil || diary?.who != day?.who { await load() } }

    /// Deneme hesap başına bir kezdir.
    public func startTrial() async {
        guard let day, !busy else { return }
        busy = true
        message = nil
        do { _ = try await day.request { try await $0.startTrial() } } catch { message = (error as? DiaryError)?.message }
        await load()
        busy = false
    }

    public func clearMessage() { if !busy { message = nil } }
}
