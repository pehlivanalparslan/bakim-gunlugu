import SwiftUI

@main
struct BakimGunluguApp: App {
    var body: some Scene {
        WindowGroup { RootView() }
    }
}

/// Gerçek sensör verisi ile sentetik günlük ayrı sekmelerdedir; birbirine karışmaz.
private struct RootView: View {
    private enum Tab { case live, daily }
    @State private var live: LiveModel
    @State private var tab: Tab

    init() {
        let model = LiveModel()
        _live = State(initialValue: model)
        _tab = State(initialValue: model.signedIn ? .live : .daily)
    }

    var body: some View {
        TabView(selection: $tab) {
            LiveScreen(model: live).tabItem { Label("Canlı", systemImage: "waveform.path.ecg") }.tag(Tab.live)
            DailyScreen().tabItem { Label("Günlük", systemImage: "list.bullet.rectangle.portrait") }.tag(Tab.daily)
        }
        .tint(Palette.accent)
    }
}
