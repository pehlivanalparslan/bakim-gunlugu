import BakimCore
import SwiftUI

@main
struct WatchApp: App {
    init() {
        AppLanguage.restore()
        WatchModel.shared.start()
    }

    var body: some Scene {
        WindowGroup { WatchScreen(model: .shared) }
            // Telefon saat yüzü için yeni ölçüm gönderince uygulama arka planda açılır.
            .backgroundTask(.watchConnectivity) { await WatchModel.shared.receivePending() }
    }
}

private struct WatchScreen: View {
    let model: WatchModel
    @Environment(\.scenePhase) private var scenePhase

    var body: some View {
        // Yeni ölçüm gelmese de değer 15 dakikada "Güncel değil" olur.
        TimelineView(.periodic(from: .now, by: 30)) { context in
            if model.saved == nil {
                message(tr("Şeker görünmüyor"), tr("iPhone'da Bakım Günlüğü'nün Canlı sekmesinde \"Uygulama dışında göster\"i açın, Apple Watch'ı seçin."))
            } else if model.saved?.rejected != nil {
                message(tr("Yeniden giriş gerekiyor"), tr("iPhone'da Bakım Günlüğü'nü açıp kaynağa yeniden bağlanın."))
            } else {
                VStack(alignment: .leading, spacing: 2) {
                    if let person = model.saved?.person { Text(person).font(.caption2).foregroundStyle(.secondary).lineLimit(1) }
                    SmallGlance(glance: model.glance(now: context.date), recent: model.saved?.recent ?? [])
                }
            }
        }
        .padding(.horizontal, 6)
        .task(id: scenePhase) { if scenePhase == .active { await model.follow() } }
    }

    private func message(_ title: String, _ detail: String) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 6) {
                Text(title).font(.headline)
                Text(detail).font(.footnote).foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}
