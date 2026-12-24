import BakimCore
import SwiftUI

@main
struct BakimGunluguApp: App {
    var body: some Scene {
        WindowGroup { RootView() }
    }
}

/// Sensörün canlı verisi ile günlük ayrı sekmelerdedir; birbirine karışmaz.
private struct RootView: View {
    fileprivate enum Tab { case live, daily }
    @State private var live: LiveModel
    @State private var day: DayModel
    @State private var tab: Tab

    init() {
        let model = LiveModel()
        _live = State(initialValue: model)
        // Simülatörden geliştirme bilgisayarındaki örnek arka uç. Şema ortam değişkeni API_URL ile değiştirilir.
        let sample = URL(string: ProcessInfo.processInfo.environment["API_URL"] ?? "http://localhost:8080")!
        _day = State(initialValue: DayModel(store: DiaryKeychain(), sample: DiaryClient(baseURL: sample)))
        _tab = State(initialValue: model.signedIn ? .live : .daily)
    }

    var body: some View {
        VStack(spacing: 0) {
            // Sistemin sekme çubuğu ortada "+" düğmesine izin vermez; yerini TabBar alır.
            TabView(selection: $tab) {
                LiveScreen(model: live).toolbar(.hidden, for: .tabBar).tag(Tab.live)
                DailyScreen(model: day).toolbar(.hidden, for: .tabBar).tag(Tab.daily)
            }
            TabBar(tab: $tab, add: add)
        }
        .ignoresSafeArea(.keyboard)
        .background(Palette.background)
        .tint(Palette.accent)
        .task { day.load("today") }
        .sheet(isPresented: Binding { day.connecting } set: { if !$0 { day.closeConnect() } }) {
            DiarySignIn(model: day, connecting: true)
        }
        .sheet(item: Binding { day.draft } set: { if $0 == nil { day.closeDraft() } }) { draft in
            EntryForm(model: day, opened: draft) { tab = .daily }
        }
    }

    /// Kayıt eklenemiyorsa nedeni Günlük sekmesinde yazar: giriş gerekir veya gün alınamamıştır.
    private func add() {
        if day.canAdd { day.add(today: tab == .live) } else { tab = .daily }
    }
}

private struct TabBar: View {
    @Binding var tab: RootView.Tab
    let add: () -> Void

    var body: some View {
        HStack(spacing: 0) {
            item(.live, "Canlı", "waveform.path.ecg")
            Button(action: add) {
                Image(systemName: "plus")
                    .font(.system(size: 24, weight: .semibold))
                    .foregroundStyle(Palette.onAccent)
                    .frame(width: 58, height: 58)
                    .background(Palette.accent, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Kayıt ekle")
            item(.daily, "Günlük", "list.bullet.rectangle.portrait")
        }
        .frame(maxWidth: 640)
        .padding(.horizontal, 20)
        .padding(.vertical, 8)
        .frame(maxWidth: .infinity)
        .background(Palette.background)
        .rowLine()
        .accessibilityElement(children: .contain)
        .accessibilityLabel("Ana gezinme")
    }

    private func item(_ value: RootView.Tab, _ title: String, _ symbol: String) -> some View {
        let on = tab == value
        return Button { tab = value } label: {
            VStack(spacing: 3) {
                Image(systemName: symbol).font(.system(size: 20, weight: .medium)).frame(height: 24)
                Text(title).type(TypeStyle(size: 12, weight: .semibold, maxScale: 1.6))
            }
            .foregroundStyle(on ? Palette.accent : Palette.textMuted)
            .frame(maxWidth: .infinity, minHeight: 52)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(title)
        .accessibilityAddTraits(on ? .isSelected : [])
    }
}
