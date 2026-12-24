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
        AppLanguage.restore()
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
    @State private var tasks: TaskModel
    @State private var sharing: SharingModel
    @State private var health: HealthModel
    @State private var export: DiaryExport
    @State private var tab: Tab
    @State private var adding = false
    /// Menüde seçilen tür; formu menü kapanınca açılır, iki ekran üst üste açılamaz.
    @State private var chosen: AddKind?
    @Environment(\.scenePhase) private var scenePhase

    private struct CareKey: Equatable { let who: String?; let me: Me?; let active: Bool; let language: String }
    private struct RemoteKey: Equatable { let source: Int; let token: String?; let active: Bool; let language: String }

    init() {
        let model = LiveModel.shared
        _live = State(initialValue: model)
        // Simülatörden geliştirme bilgisayarındaki örnek arka uç. Şema ortam değişkeni API_URL ile değiştirilir.
        let sample = URL(string: ProcessInfo.processInfo.environment["API_URL"] ?? "http://localhost:8080")!
        let diary = DayModel(store: DiaryKeychain(), sample: DiaryClient(baseURL: sample))
        _day = State(initialValue: diary)
        _export = State(initialValue: DiaryExport(diary: diary))
        _care = State(initialValue: CareModel(day: diary))
        _tasks = State(initialValue: TaskModel(day: diary))
        _sharing = State(initialValue: SharingModel(day: diary))
        _health = State(initialValue: HealthModel(day: diary) { smallJpeg($0, pixels: documentPixels) })
        _tab = State(initialValue: model.signedIn ? .live : .daily)
    }

    var body: some View {
        tabs
            .ignoresSafeArea(.keyboard)
            .background(Palette.background)
            .tint(Palette.accent)
            .task { day.load("today") }
            .environment(\.locale, Language.locale)
            // Sunucunun yazdığı metinler de yeni dilde gelsin; diğer sekmeler kendileri yeniden okur.
            .onChange(of: Language.code) { if !day.signedOut { day.retry() } }
            // İzin daraldıysa kişi göremediği sekmede kalmaz.
            .onChange(of: shown) { if !shown.contains(tab) { tab = .daily } }
            // Başka uygulamadan paylaşılan belge. Açık bir form varsa kapanınca açılır.
            .onOpenURL { url in
                guard let file = sharedFile(url) else { return }
                health.receive([file])
                // Giren kişi henüz bilinmiyorsa izinler gelince sekme kalır veya kapanır.
                if day.me == nil || day.seesCare { tab = .care }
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
            .task(id: RemoteKey(source: live.connection, token: RemoteUpdate.shared.startToken, active: scenePhase == .active, language: Language.code)) {
                if scenePhase == .active { await RemoteUpdate.shared.sync(live, day) }
            }
            // Başka cihazda yapılan değişiklik de hatırlatmalara yansısın diye uygulama her açıldığında Bakım bölümü okunur.
            .task(id: CareKey(who: day.signedOut ? nil : day.who, me: day.me, active: scenePhase == .active, language: Language.code)) {
                if Reminders.shared.on || OfflineCards.shared.on, scenePhase == .active, day.personal, !day.signedOut { await care.load() }
            }
            .task(id: care.view?.now) {
                guard let who = day.who, let view = care.view else { return }
                OfflineCards.shared.update(who, view)
                if day.may("care") { await Reminders.shared.update(view) }
            }
            .onChange(of: day.who) {
                Reminders.shared.clear()
                OfflineCards.shared.turnOff()
            }
            // Geri alınan iznin hatırlatması ve kartı telefonda kalmaz. İzinler henüz bilinmiyorsa (internetsiz açılış) dokunulmaz.
            .onChange(of: day.me) {
                guard day.me != nil else { return }
                if !day.may("care") { Reminders.shared.clear() }
                if !day.may("card") { OfflineCards.shared.turnOff() }
            }
            .onChange(of: OfflineCards.shared.asked, initial: true) {
                if OfflineCards.shared.asked, shown.contains(.care) { tab = .care }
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

    private var tabs: some View {
        VStack(spacing: 0) {
            // Sistemin sekme çubuğu ortada "+" düğmesine izin vermez; yerini TabBar alır.
            TabView(selection: $tab) {
                LiveScreen(model: live, day: day, export: export).toolbar(.hidden, for: .tabBar).tag(Tab.live)
                DailyScreen(model: day, sharing: sharing).toolbar(.hidden, for: .tabBar).tag(Tab.daily)
                ReportScreen(model: day, visible: tab == .report).toolbar(.hidden, for: .tabBar).tag(Tab.report)
                CareScreen(model: care, tasks: tasks, health: health).toolbar(.hidden, for: .tabBar).tag(Tab.care)
            }
            TabBar(tab: $tab, shown: shown, add: addButton)
        }
        .sheet(isPresented: $adding, onDismiss: {
            guard let kind = chosen else { return }
            chosen = nil
            add(kind)
        }) {
            AddMenu(kinds: day.addKinds) { chosen = $0; adding = false } close: { adding = false }
        }
    }

    /// Kişiyle paylaşılan sekmeler.
    private var shown: [Tab] {
        // Davetli kişinin izinleri sunucuya ulaşılınca öğrenilir; telefondaki kart o zamana kadar da açılabilsin.
        let care = day.seesCare || day.me == nil && OfflineCards.shared.on
        return [.live, .daily] + (day.seesReport ? [.report] : []) + (care ? [.care] : [])
    }

    private var sheetOpen: Bool { adding || day.connecting || day.draft != nil || care.form != nil || tasks.opened || sharing.opened }

    /// Yeni veri gelince, kaydetme açılınca, günlüğe girilince veya uygulama öne gelince aktarım yeniden başlar.
    private struct ExportKey: Equatable {
        let data: Date?
        let connection: Int
        let on: Bool
        let diary: DiaryLogin?
        let me: Me?
        let signedOut: Bool
        let active: Bool
    }

    private func exportKey(_ data: Date?) -> ExportKey {
        ExportKey(data: data, connection: live.connection, on: live.export.on, diary: day.login, me: day.me, signedOut: day.signedOut,
                  active: scenePhase == .active)
    }

    /// Kayıt ekleyemeyen kişide nil.
    private var addButton: (() -> Void)? {
        if day.addKinds.isEmpty { return nil }
        return { adding = true }
    }

    /// Kayıt eklenemiyorsa nedeni Günlük sekmesinde yazar: giriş gerekir veya gün alınamamıştır.
    private func add(_ kind: AddKind) {
        if let type = kind.entry {
            if day.canAdd { day.add(today: tab != .daily, type: type) } else { tab = .daily }
            return
        }
        tab = .care
        // Form, bölümün verisiyle açılır: önceki süreler ve ölçü türleri oradan gelir. Okunamazsa nedeni Bakım sekmesinde yazar.
        Task {
            if kind.measure != nil, health.view == nil { await health.load() } else if kind.care != nil, care.view == nil { await care.load() } else {
                try? await Task.sleep(for: .seconds(0.3))
            }
            guard tab == .care, !sheetOpen, health.form == nil, !day.signedOut else { return }
            if let type = kind.measure { health.addMeasure(type) } else if let kind = kind.care { care.add(kind) }
        }
    }
}

private struct TabBar: View {
    @Binding var tab: RootView.Tab
    let shown: [RootView.Tab]
    /// Kayıt ekleyemeyen kişide nil; düğme görünmez.
    let add: (() -> Void)?

    var body: some View {
        HStack(spacing: 0) {
            item(.live, tr("Canlı"), "waveform.path.ecg")
            item(.daily, tr("Günlük"), "list.bullet.rectangle.portrait")
            if let add {
                Button(action: add) {
                    Image(systemName: "plus")
                        .font(.system(size: 24, weight: .semibold))
                        .foregroundStyle(Palette.onAccent)
                        .frame(width: 58, height: 58)
                        .background(Palette.accent, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
                }
                .buttonStyle(.plain)
                .accessibilityLabel(tr("Kayıt ekle"))
            }
            if shown.contains(.report) { item(.report, tr("Rapor"), "chart.bar") }
            if shown.contains(.care) { item(.care, tr("Bakım"), "cross.case") }
        }
        .frame(maxWidth: 640)
        .padding(.horizontal, 20)
        .padding(.vertical, 8)
        .frame(maxWidth: .infinity)
        .background(Palette.background)
        .rowLine()
        .accessibilityElement(children: .contain)
        .accessibilityLabel(tr("Ana gezinme"))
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
