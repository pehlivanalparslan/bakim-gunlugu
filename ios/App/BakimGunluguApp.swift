import BackgroundTasks
import BakimCore
import SwiftUI

/// project.yml'deki izinli görev adıyla aynıdır.
private let refreshTask = "org.bakimgunlugu.app.yenile"

@main
struct BakimGunluguApp: App {
    @UIApplicationDelegateAdaptor private var shortcuts: ShortcutDelegate
    @Environment(\.scenePhase) private var scenePhase

    init() {
        // iOS uygulamayı sensör için arka planda ekransız açtığında da çalışır.
        SensorWake.shared.start()
        RemoteUpdate.shared.start()
        Reminders.shared.start()
    }

    var body: some Scene {
        WindowGroup { RootView() }
            .onChange(of: scenePhase) {
                if scenePhase == .background { Self.enteredBackground() }
            }
            // Sensör yakında değilken tek ücretsiz yol; ne zaman çalışacağına iOS karar verir.
            .backgroundTask(.appRefresh(refreshTask)) {
                Self.scheduleRefresh()
                await LiveModel.shared.wake()
            }
    }

    private nonisolated static func scheduleRefresh() {
        let request = BGAppRefreshTaskRequest(identifier: refreshTask)
        request.earliestBeginDate = .now.addingTimeInterval(5 * 60)
        try? BGTaskScheduler.shared.submit(request)
    }

    private static func enteredBackground() {
        scheduleRefresh()
        #if DEBUG
        // Simülatörde sensör yoktur; arayüz testi arka planda uyanmayı bununla dener.
        if let delay = ProcessInfo.processInfo.environment["WAKE_AFTER"].flatMap(Double.init) {
            Background.run("test") {
                try? await Task.sleep(for: .seconds(delay))
                await LiveModel.shared.wake()
            }
        }
        #endif
    }
}

/// Sensörün canlı verisi ile günlük ayrı sekmelerdedir; birbirine karışmaz.
private struct RootView: View {
    fileprivate enum Tab { case live, daily, report, care }
    @State private var live: LiveModel
    @State private var day: DayModel
    @State private var care: CareModel
    @State private var health: HealthModel
    @State private var export: DiaryExport
    @State private var tab: Tab
    @Environment(\.scenePhase) private var scenePhase

    private struct CareKey: Equatable { let address: String?; let active: Bool }
    private struct RemoteKey: Equatable { let source: Int; let token: String?; let active: Bool }

    init() {
        let model = LiveModel.shared
        _live = State(initialValue: model)
        // Simülatörden geliştirme bilgisayarındaki örnek arka uç. Şema ortam değişkeni API_URL ile değiştirilir.
        let sample = URL(string: ProcessInfo.processInfo.environment["API_URL"] ?? "http://localhost:8080")!
        let diary = DayModel(store: DiaryKeychain(), sample: DiaryClient(baseURL: sample))
        _day = State(initialValue: diary)
        _export = State(initialValue: DiaryExport(diary: diary))
        _care = State(initialValue: CareModel(day: diary))
        _health = State(initialValue: HealthModel(day: diary) { smallJpeg($0, pixels: documentPixels) })
        _tab = State(initialValue: model.signedIn ? .live : .daily)
    }

    var body: some View {
        VStack(spacing: 0) {
            // Sistemin sekme çubuğu ortada "+" düğmesine izin vermez; yerini TabBar alır.
            TabView(selection: $tab) {
                LiveScreen(model: live, day: day, export: export).toolbar(.hidden, for: .tabBar).tag(Tab.live)
                DailyScreen(model: day).toolbar(.hidden, for: .tabBar).tag(Tab.daily)
                ReportScreen(model: day, visible: tab == .report).toolbar(.hidden, for: .tabBar).tag(Tab.report)
                CareScreen(model: care, health: health).toolbar(.hidden, for: .tabBar).tag(Tab.care)
            }
            TabBar(tab: $tab, add: add)
        }
        .ignoresSafeArea(.keyboard)
        .background(Palette.background)
        .tint(Palette.accent)
        .task { day.load("today") }
        // Başka uygulamadan paylaşılan belge. Açık bir form varsa kapanınca açılır.
        .onOpenURL { url in
            guard let file = sharedFile(url) else { return }
            health.receive([file])
            tab = .care
        }
        .task(id: "\(tab == .care) \(sheetOpen) \(health.waitingCount)") {
            guard tab == .care, !sheetOpen, health.waitingCount > 0 else { return }
            // Kapanan formun üstüne yeni form açılamaz.
            try? await Task.sleep(for: .seconds(0.7))
            if !Task.isCancelled { await health.openWaiting() }
        }
        .task(id: exportKey(live.readings.last?.time)) {
            guard scenePhase == .active, let source = live.client, let login = live.login else { return }
            await export.sendGlucose(live.readings, from: source, login, live.export) { live.updateExport(login, $0) }
        }
        .task(id: exportKey(live.insulinReadAt)) {
            guard scenePhase == .active, let source = live.client as? any InsulinSource, let login = live.login,
                  let insulin = live.insulin else { return }
            await export.sendInsulin(insulin, from: source, login, live.export) { live.updateExport(login, $0) }
        }
        // Kaynak değişince, telefonun bildirim anahtarı yenilenince ve uygulama öne gelince sunucu da güncellenir.
        .task(id: RemoteKey(source: live.connection, token: RemoteUpdate.shared.startToken, active: scenePhase == .active)) {
            if scenePhase == .active { await RemoteUpdate.shared.sync(live, day) }
        }
        // Başka cihazda yapılan değişiklik de hatırlatmalara yansısın diye uygulama her açıldığında Bakım bölümü okunur.
        .task(id: CareKey(address: day.personal && !day.signedOut ? day.login?.address : nil, active: scenePhase == .active)) {
            if Reminders.shared.on || OfflineCards.shared.on, scenePhase == .active, day.personal, !day.signedOut { await care.load() }
        }
        .task(id: care.view?.now) {
            guard day.personal, let view = care.view else { return }
            if let address = care.address { OfflineCards.shared.update(address, view) }
            await Reminders.shared.update(view)
        }
        .onChange(of: day.login?.address) {
            Reminders.shared.clear()
            OfflineCards.shared.turnOff()
        }
        .onChange(of: OfflineCards.shared.asked, initial: true) {
            if OfflineCards.shared.asked { tab = .care }
            OfflineCards.shared.asked = false
        }
        .sheet(isPresented: Binding { OfflineCards.shared.opened != nil } set: { if !$0 { OfflineCards.shared.opened = nil } }) {
            OfflineCardSheet()
        }
        .sheet(isPresented: Binding { day.connecting } set: { if !$0 { day.closeConnect() } }) {
            DiarySignIn(model: day, connecting: true)
        }
        .sheet(item: Binding { day.draft } set: { if $0 == nil { day.closeDraft() } }) { draft in
            EntryForm(model: day, opened: draft) { tab = .daily }
        }
    }

    private var sheetOpen: Bool { day.connecting || day.draft != nil || care.form != nil }

    /// Yeni veri gelince, kaydetme açılınca, günlüğe girilince veya uygulama öne gelince aktarım yeniden başlar.
    private struct ExportKey: Equatable {
        let data: Date?
        let connection: Int
        let on: Bool
        let diary: DiaryLogin?
        let signedOut: Bool
        let active: Bool
    }

    private func exportKey(_ data: Date?) -> ExportKey {
        ExportKey(data: data, connection: live.connection, on: live.export.on, diary: day.login, signedOut: day.signedOut,
                  active: scenePhase == .active)
    }

    /// Kayıt eklenemiyorsa nedeni Günlük sekmesinde yazar: giriş gerekir veya gün alınamamıştır.
    private func add() {
        if day.canAdd { day.add(today: tab != .daily) } else { tab = .daily }
    }
}

private struct TabBar: View {
    @Binding var tab: RootView.Tab
    let add: () -> Void

    var body: some View {
        HStack(spacing: 0) {
            item(.live, "Canlı", "waveform.path.ecg")
            item(.daily, "Günlük", "list.bullet.rectangle.portrait")
            Button(action: add) {
                Image(systemName: "plus")
                    .font(.system(size: 24, weight: .semibold))
                    .foregroundStyle(Palette.onAccent)
                    .frame(width: 58, height: 58)
                    .background(Palette.accent, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Kayıt ekle")
            item(.report, "Rapor", "chart.bar")
            item(.care, "Bakım", "cross.case")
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
