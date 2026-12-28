import BakimCore
import Security
import SwiftUI

/// Acil durum kartının internetsiz kopyası. Kişi açarsa anahtar zincirinde şifreli saklanır; süresi dolunca veya bağlantı kalkınca silinir.
@MainActor @Observable
final class OfflineCards {
    static let shared = OfflineCards()

    private(set) var on = UserDefaults.standard.bool(forKey: "offline-card")
    private(set) var failed = false
    var opened: OfflineCard?
    /// Ana ekrandaki kısayolla kart istendi ama telefonda kopya yok; Bakım sekmesi açılır.
    var asked = false

    private let item = KeychainItem<OfflineCard>(service: "org.bakimgunlugu.card", accessible: kSecAttrAccessibleWhenUnlockedThisDeviceOnly)

    private init() {
        // Anahtar zinciri uygulama silinince de kalır; izin yoksa eski kopya kaldırılır.
        if !on { try? item.delete() }
    }

    /// Telefonda tek kart durur; birden çok günlüklü sunucuda hangisinin olduğu.
    func isOn(for address: String) -> Bool {
        guard on, let saved = item.load() else { return on }
        return saved.address == address || !sameAccount(saved.address, address)
    }

    func turnOn(_ address: String, _ view: CareView, _ person: String?) {
        failed = (try? item.save(OfflineCard(address: address, syncedAt: view.now, card: view.card, person: person))) == nil
        set(!failed)
    }

    func turnOff() {
        try? item.delete()
        opened = nil
        failed = false
        set(false)
    }

    private func set(_ value: Bool) {
        on = value
        UserDefaults.standard.set(value, forKey: "offline-card")
    }

    /// Kart her okunduğunda kopya yenilenir. Başka günlüğün kopyası üstüne yazılmaz, silinir; aynı hesabın öteki günlüğününki durur.
    func update(_ address: String, _ view: CareView, _ person: String?) {
        guard on else { return }
        if let saved = item.load(), saved.address != address { return sameAccount(saved.address, address) ? () : turnOff() }
        turnOn(address, view, person)
    }

    /// Kart artık bu günlükte paylaşılmıyor.
    func turnOff(for address: String) { if isOn(for: address) { turnOff() } }

    /// Erişimi biten veya silinen günlüğün kartı kalmaz.
    func keepOnly(_ addresses: Set<String>) {
        if on, let saved = item.load(), !addresses.contains(saved.address) { turnOff() }
    }

    /// Süresi dolan kopya açılmaz ve silinir.
    func load() -> OfflineCard? {
        guard on, let saved = item.load() else { return nil }
        if saved.canOpen(.now) { return saved }
        try? item.delete()
        return nil
    }

    func open() {
        opened = load()
        asked = opened == nil
    }
}

struct OfflineCardSheet: View {
    /// Ekran kapanırken modeldeki kopya silinmiştir; son hali görünür kalsın.
    @State private var card = OfflineCards.shared.opened

    var body: some View {
        Page {
            VStack(alignment: .leading, spacing: 12) {
                SheetHeader(title: tr("Acil durum kartı"), closeLabel: tr("Kapat")) { OfflineCards.shared.opened = nil }
                if let card {
                    VStack(alignment: .leading, spacing: 12) {
                        if let person = card.person { Text(tr("Günlük:") + " " + person).type(.section).padding(.horizontal, 8) }
                        muted(tr("İnternetsiz kopya. Son eşitleme {0}. Sonraki değişiklikler burada görünmez.", formatDateTime(card.syncedAt))).padding(.horizontal, 8)
                        if card.clockWrong(.now) { Notice { WarningText(tr("Telefonun saati yanlış olabilir; planın geçerliliğini kontrol edin.")) } }
                        VStack(alignment: .leading, spacing: 10) { CardContent(view: card.card, status: card.status(.now)) }.card()
                    }
                    .padding(.horizontal, 12)
                }
            }
        }
    }
}

/// Kartın kendisi; internetli ve internetsiz ekranda aynıdır.
struct CardContent: View {
    let view: CareView.Card
    let status: String

    var body: some View {
        let card = view.card
        Text(tr("{0}, Tip 1 diyabetli.", card?.name ?? tr("Adı yazılmadı"))).type(.bodyStrong)
        let plan = tr("Plan: {0}", planStatuses[status] ?? tr("Durumu bilinmiyor"))
        if status == "ok" { muted(plan) } else { Notice { WarningText(plan) } }
        ForEach(lines(card), id: \.self) { Text($0).type(.body) }
        ForEach(view.sections, id: \.title) { section in
            Text(section.title).type(.bodyStrong).padding(.top, 4).accessibilityAddTraits(.isHeader)
            ForEach(Array(section.steps.enumerated()), id: \.offset) { index, step in Text("\(index + 1). \(step)").type(.body) }
        }
        ForEach(Array((card?.contacts ?? []).enumerated()), id: \.offset) { _, contact in
            call(contact.name + (contact.role.map { " (\(contactRoles[$0]))" } ?? ""), contact.phone)
        }
        call(tr("Acil çağrı"), "112")
    }

    private func lines(_ card: CareCard?) -> [String] {
        let fields: [(String, String?)] = [
            (tr("Kilo"), card?.weightKg.map { "\(formatNumber($0)) kg" }), (tr("Cihazlar"), card?.devices), (tr("Glukagon"), card?.glucagon),
            (tr("Malzeme"), card?.supplies), (tr("Not"), card?.notes), (tr("Planı onaylayan"), card?.approvedBy),
            (tr("Onay tarihi"), card?.approvedOn.map(formatDate)), (tr("Geçerlilik sonu"), card?.validUntil.map(formatDate)),
            (tr("Son güncelleme"), card?.updatedAt.map(formatDateTime)),
        ]
        return fields.compactMap { label, value in value.map { "\(label): \($0)" } }
    }

    /// iPhone aramadan önce onay ister.
    @ViewBuilder
    private func call(_ name: String, _ phone: String) -> some View {
        if let url = URL(string: "tel:\(phone.filter { $0.isASCII && $0.isNumber || $0 == "+" })") {
            Link(destination: url) {
                Label("\(name): \(phone)", systemImage: "phone")
                    .type(.bodyStrong)
                    .foregroundStyle(Palette.accent)
                    .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
                    .contentShape(Rectangle())
            }
        }
    }
}

/// Uygulama simgesine basılı tutunca çıkan "Acil durum kartı" kısayolu ve iOS'un bildirim anahtarı.
final class ShortcutDelegate: NSObject, UIApplicationDelegate {
    func application(_ application: UIApplication, didRegisterForRemoteNotificationsWithDeviceToken token: Data) { RemoteAlerts.shared.received(token) }
    func application(_ application: UIApplication, didFailToRegisterForRemoteNotificationsWithError error: any Error) { RemoteAlerts.shared.failed() }

    func application(_ application: UIApplication, configurationForConnecting session: UISceneSession,
                     options: UIScene.ConnectionOptions) -> UISceneConfiguration {
        if options.shortcutItem != nil { OfflineCards.shared.open() }
        let configuration = UISceneConfiguration(name: nil, sessionRole: session.role)
        configuration.delegateClass = ShortcutScene.self
        return configuration
    }
}

final class ShortcutScene: NSObject, UIWindowSceneDelegate {
    func windowScene(_ windowScene: UIWindowScene, performActionFor shortcutItem: UIApplicationShortcutItem,
                     completionHandler: @escaping (Bool) -> Void) {
        OfflineCards.shared.open()
        completionHandler(true)
    }
}
