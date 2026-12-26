import AppIntents
import BakimCore

/// Kestirmeler uygulamasında görünür. "Her gün şu saatte" otomasyonuna eklenirse iOS'un 8 saatlik sınırı,
/// uygulama açılmadan aşılır.
struct ShowLiveGlucoseIntent: LiveActivityIntent {
    static let title: LocalizedStringResource = "Canlı şekeri yenile"
    static let description = IntentDescription("Kilit ekranındaki canlı şekeri yeniden başlatır ve son ölçümü alır.")

    func perform() async throws -> some IntentResult {
        await LiveModel.shared.showLive()
        return .result()
    }
}

/// "Şekerim kaç?" Uygulama açılmadan yanıtlanır. Sağlık verisi olduğu için kilitli telefon önce sahibini doğrular.
struct AskGlucoseIntent: AppIntent {
    static let title: LocalizedStringResource = "Şekerim kaç?"
    static let description = IntentDescription("Son ölçümü saatiyle birlikte söyler. Yorum ve doz önerisi içermez.")
    static let authenticationPolicy: IntentAuthenticationPolicy = .requiresAuthentication

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        let text = await LiveModel.shared.spokenAnswer()
        return .result(dialog: IntentDialog(stringLiteral: text))
    }
}

enum ProfileChoice: String, AppEnum {
    case day, sleep, school, sport

    static let typeDisplayRepresentation: TypeDisplayRepresentation = "Uyarı profili"
    static let caseDisplayRepresentations: [ProfileChoice: DisplayRepresentation] = [
        .day: "Olağan", .sleep: "Uyku", .school: "Okul", .sport: "Spor",
    ]
}

/// Uyarı profilini uygulamayı açmadan değiştirir; Kestirmeler'de otomasyona ve Odak'a bağlanabilir.
struct ChangeProfileIntent: AppIntent {
    static let title: LocalizedStringResource = "Uyarı profilini değiştir"
    static let description = IntentDescription("Şeker uyarılarının sınırlarını seçilen süre boyunca başka profile geçirir. Süre dolunca kendiliğinden biter.")
    static let authenticationPolicy: IntentAuthenticationPolicy = .requiresAuthentication

    @Parameter(title: "Profil") var profile: ProfileChoice
    @Parameter(title: "Süre (saat)", default: 2, inclusiveRange: (1, 8)) var hours: Int

    static var parameterSummary: some ParameterSummary { Summary("\(\.$hours) saat boyunca \(\.$profile) profiline geç") }

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        let next = AlertProfile(rawValue: profile.rawValue)!, length = hours
        await GlucoseAlerts.shared.change(LiveModel.shared.readings) { $0.choose(next, hours: length, now: .now) }
        let text = GlucoseAlerts.shared.on ? tr("{0} profili {1} saat geçerli.", next.title, length)
            : tr("{0} profili seçildi ama şeker uyarıları kapalı. Bakım Günlüğü'nün Canlı sekmesinden açın.", next.title)
        return .result(dialog: IntentDialog(stringLiteral: text))
    }
}

/// Siri'ye söylenebilen cümleler. Apple her cümlede uygulamanın adını ister. İngilizceleri en.lproj/AppShortcuts.strings içindedir.
struct CareShortcuts: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(intent: AskGlucoseIntent(), phrases: ["\(.applicationName) şekerim kaç", "\(.applicationName) şeker kaç", "\(.applicationName) ile şekerimi söyle"],
                    shortTitle: "Şekerim kaç?", systemImageName: "drop")
        AppShortcut(intent: ChangeProfileIntent(), phrases: ["\(.applicationName) uyarı profilini değiştir", "\(.applicationName) profil değiştir"],
                    shortTitle: "Uyarı profilini değiştir", systemImageName: "bell")
        AppShortcut(intent: ShowLiveGlucoseIntent(), phrases: ["\(.applicationName) canlı şekeri yenile"],
                    shortTitle: "Canlı şekeri yenile", systemImageName: "arrow.clockwise")
    }
}
