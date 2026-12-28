import BackgroundTasks
import BakimCore
import SwiftUI
import WidgetKit

/// project.yml'deki izinli görev adıyla aynıdır.
private let refreshTask = "org.bakimgunlugu.app.yenile"

@main
struct BakimGunluguApp: App {
    @UIApplicationDelegateAdaptor private var shortcuts: ShortcutDelegate
    @Environment(\.scenePhase) private var scenePhase

    init() {
        AppLanguage.restore()
        AppDesign.restore()
        AppLimits.restore()
        // iOS uygulamayı arka planda ekransız açtığında da çalışır.
        RemoteUpdate.shared.start()
        Reminders.shared.start()
        Attentions.shared.start()
        WatchLink.shared.start()
    }

    var body: some Scene {
        WindowGroup { RootView().environment(\.bigButtons, Ease.shared.prefs.big) }
            .onChange(of: scenePhase) {
                if scenePhase == .active {
                    StayAwake.shared.end()
                    RemoteAlerts.shared.start()
                }
                if scenePhase == .background { Self.enteredBackground() }
                // Canlı etkinlik uygulama önde değilken açılamamış olabilir; hangi sekme açık olursa olsun yeniden denenir.
                // Çalışana dokunulmaz: uzaktan gelen ölçüm bellektekinden yeni olabilir.
                if scenePhase == .active, !LiveActivity.isRunning { Task { await LiveModel.shared.present(canStart: true) } }
            }
            // Uygulama durdurulduysa yeniden uyandırır; ne zaman çalışacağına iOS karar verir.
            .backgroundTask(.appRefresh(refreshTask)) {
                Self.scheduleRefresh()
                await StayAwake.shared.begin()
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
        StayAwake.shared.begin()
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
    @State private var news: NewsModel
    @State private var export: DiaryExport
    @State private var pump: PumpModel
    @State private var attention: AttentionModel
    @State private var people: PeopleModel
    @State private var tab: Tab
    @State private var adding = false
    @State private var needsConnection = false
    @State private var listening = false
    @State private var settings = false
    @State private var helping = false
    @State private var guide = !Setup.shared.guideSeen
    /// Uygulanacak sesli komut; ses penceresi kapanınca uygulanır, iki ekran üst üste açılamaz.
    @State private var said: Said?
    /// Menüde seçilen tür; formu menü kapanınca açılır, iki ekran üst üste açılamaz.
    @State private var chosen: AddKind?
    @Environment(\.scenePhase) private var scenePhase

    private struct Said { let command: VoiceCommand; let text: String }
    private struct CareKey: Equatable { let who: String?; let me: Me?; let active: Bool; let language: String }
    private struct RemoteKey: Equatable { let source: Int; let who: String?; let person: String?; let token: String?; let active: Bool; let language: String }

    init() {
        let model = LiveModel.shared
        _live = State(initialValue: model)
        let diary = DayModel(store: DiaryKeychain(), sample: Self.sample.map { DiaryClient(baseURL: $0) })
        _day = State(initialValue: diary)
        _pump = State(initialValue: PumpModel.shared)
        _export = State(initialValue: DiaryExport(diary: diary))
        _attention = State(initialValue: AttentionModel(day: diary))
        _people = State(initialValue: PeopleModel(day: diary))
        _care = State(initialValue: CareModel(day: diary))
        _tasks = State(initialValue: TaskModel(day: diary))
        _sharing = State(initialValue: SharingModel(day: diary))
        _health = State(initialValue: HealthModel(day: diary) { smallJpeg($0, pixels: documentPixels) })
        _news = State(initialValue: NewsModel(day: diary))
        _tab = State(initialValue: model.signedIn || diary.notConnected ? .live : .daily)
    }

    /// Simülatörden geliştirme bilgisayarındaki örnek arka uç; şema ortam değişkeni API_URL ile değiştirilir. Gerçek telefonda yoktur.
    private static var sample: URL? {
        let environment = ProcessInfo.processInfo.environment
        if let address = environment["API_URL"] { return URL(string: address) }
        #if targetEnvironment(simulator)
        // Arayüz testi, gerçek telefondaki ilk açılışı böyle dener.
        return environment["NO_SAMPLE"] == nil ? URL(string: "http://localhost:8080") : nil
        #else
        return nil
        #endif
    }

    var body: some View {
        ZStack {
            screens.accessibilityHidden(people.covers)
            // Rehber açıkken aynı sayfalar onun üstünde gösterilir.
            if people.covers, !guide { PeoplePages(model: people) }
        }
        .tint(Palette.accent)
        .onChange(of: guide, initial: true) { day.invitePlace = guide ? .setup : .main }
        // Pencerenin altında kalmasın.
        .onChange(of: people.covers) { if people.covers { (settings, adding, listening) = (false, false, false) } }
        .environment(\.locale, Language.locale)
        // Pencereler de alır: her form kimin günlüğüne yazdığını gösterir.
        .environment(\.whose, day.person)
        .onChange(of: day.account) {
            guard let login = day.login, let ids = day.account?.diaries.map(\.id) else { return }
            Reminders.shared.keepOnly(ids)
            RemoteAlerts.shared.keepOnly(ids)
            OfflineCards.shared.keepOnly(Set(ids.map { id in
                var other = login
                other.diary = id
                return other.who
            }))
        }
    }

    private var screens: some View {
        tabs
            .ignoresSafeArea(.keyboard)
            .background(Palette.background)
            .tint(Palette.accent)
            .background(EaseApplier(prefs: Ease.shared.prefs))
            .task { day.load("today") }
            .environment(\.locale, Language.locale)
            // Sunucunun yazdığı metinler de yeni dilde gelsin; diğer sekmeler kendileri yeniden okur.
            .onChange(of: Language.code) { if !day.signedOut { day.retry() } }
            // İzin daraldıysa kişi göremediği sekmede kalmaz.
            .onChange(of: shown) { if !shown.contains(tab) { tab = .daily } }
            // Başka uygulamadan paylaşılan belge. Açık bir form varsa kapanınca açılır.
            .onOpenURL { url in
                if let link = InviteLink(url.absoluteString) { return people.receive(link) }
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
                // Pompa ayrıca bağlıysa aynı doz iki kaynaktan yazılmasın diye sensörün kaynağındaki insülin gönderilmez.
                guard scenePhase == .active, pump.login == nil, let source = live.client as? any InsulinSource, let login = live.login,
                      let insulin = live.insulin else { return }
                await export.sendInsulin(insulin, from: source, login, live.export) { live.updateExport(login, $0) }
            }
            .task(id: exportKey(pump.insulinReadAt)) {
                guard scenePhase == .active, let source = pump.client, let login = pump.login, let insulin = pump.insulin else { return }
                await export.sendInsulin(insulin, from: source, login, pump.export) { pump.updateExport(login, $0) }
            }
            // Kaynak değişince, telefonun bildirim anahtarı yenilenince ve uygulama öne gelince sunucu da güncellenir.
            .task(id: RemoteKey(source: live.connection, who: day.who, person: live.person, token: RemoteUpdate.shared.startToken, active: scenePhase == .active, language: Language.code)) {
                if scenePhase == .active { await RemoteUpdate.shared.sync(live, day) }
            }
            // Başka cihazda yapılan değişiklik de hatırlatmalara yansısın diye uygulama her açıldığında Bakım bölümü okunur.
            .task(id: CareKey(who: day.signedOut ? nil : day.who, me: day.me, active: scenePhase == .active, language: Language.code)) {
                if Reminders.shared.on || OfflineCards.shared.on, scenePhase == .active, day.personal, !day.signedOut { await care.load() }
            }
            .task(id: care.view?.now) {
                guard let who = day.who, let view = care.view else { return }
                OfflineCards.shared.update(who, view, day.person)
                if day.may("care") { await Reminders.shared.update(view, day) }
            }
            // Canlı ekran ve bileşen, günlükte belirlenen aralıkla çizer.
            .onChange(of: liveLimits, initial: true) {
                guard let limits = liveLimits, limits != GlucoseLimits.current else { return }
                AppLimits.save(limits)
                WidgetCenter.shared.reloadAllTimelines()
                Task { await LiveModel.shared.present(restart: true) }
            }
            .onChange(of: day.who) { old, new in
                RemoteAlerts.shared.sync()
                // Aynı hesabın öteki günlüğüne geçince ikisinin hatırlatması da sürer.
                if let old, let new, sameAccount(old, new) { return }
                Reminders.shared.clear()
                OfflineCards.shared.turnOff()
                Task { await Attentions.shared.forget() }
            }
            // Geri alınan iznin hatırlatması ve kartı telefonda kalmaz. İzinler henüz bilinmiyorsa (internetsiz açılış) dokunulmaz.
            .onChange(of: day.me) {
                guard day.me != nil else { return }
                if !day.may("care") { Reminders.shared.clear(diary: day.login?.diary) }
                if !day.may("card"), let who = day.who { OfflineCards.shared.turnOff(for: who) }
            }
            .onChange(of: OfflineCards.shared.asked, initial: true) {
                if OfflineCards.shared.asked, shown.contains(.care) { tab = .care }
                OfflineCards.shared.asked = false
            }
            .sheet(isPresented: Binding { OfflineCards.shared.opened != nil } set: { if !$0 { OfflineCards.shared.opened = nil } }) {
                OfflineCardSheet()
            }
            .connectsDiary(day, in: .main)
            .fullScreenCover(isPresented: $guide) {
                ZStack {
                    SetupGuide(live: live, pump: pump, day: day, close: closeGuide).accessibilityHidden(people.covers)
                    if people.covers { PeoplePages(model: people) }
                }
                .tint(Palette.accent)
                .environment(\.locale, Language.locale)
            }
            .sheet(item: Binding { day.draft } set: { if $0 == nil { day.closeDraft() } }) { draft in
                EntryForm(model: day, opened: draft) { tab = .daily }
            }
            .environment(\.design, Design.current)
    }

    private func closeGuide() {
        Setup.shared.sawGuide()
        tab = day.personal && !live.signedIn ? .daily : .live
        guide = false
    }

    private var tabs: some View {
        VStack(spacing: 0) {
            WhoseBar(people: people, note: tab == .live && live.signedIn && !export.isOn(live.export)
                ? tr("Canlı ekrandaki sensörün ölçümleri bu günlüğe yazılmıyor. Kimin sensörü olduğunu kontrol edin.") : nil)
            tools
            // Sistemin sekme çubuğu ortada "+" düğmesine izin vermez; yerini TabBar alır.
            TabView(selection: $tab) {
                LiveScreen(model: live, day: day, export: export, pump: pump, attention: attention, openDiary: { tab = .daily }, voice: { listening = true },
                           settings: { settings = true }, help: { helping = true }, add: quickAdd, ask: askNow).toolbar(.hidden, for: .tabBar).tag(Tab.live)
                DailyScreen(model: day, sharing: sharing, live: live, pump: pump, export: export) { tab = .live }.id(day.login?.diary).toolbar(.hidden, for: .tabBar).tag(Tab.daily)
                ReportScreen(model: day, visible: tab == .report) { tab = .live }.id(day.login?.diary).toolbar(.hidden, for: .tabBar).tag(Tab.report)
                CareScreen(model: care, tasks: tasks, health: health, news: news) { tab = .live }.id(day.login?.diary).toolbar(.hidden, for: .tabBar).tag(Tab.care)
            }
            TabBar(tab: $tab, shown: shown, add: addButton)
        }
        // Hangi sekme açık olursa olsun ölçüm okunur ve günlüğe yazılır.
        .task(id: PollKey(connection: live.connection, rejected: live.error?.needsSignIn == true, active: scenePhase == .active)) {
            if scenePhase == .active { await live.poll() }
        }
        .task(id: PollKey(connection: pump.connection, rejected: pump.error?.needsSignIn == true, active: scenePhase == .active)) {
            if scenePhase == .active { await pump.poll() }
        }
        .alert(tr("Önce kişisel günlüğe bağlanın"), isPresented: $needsConnection) {
            Button(tr("Kişisel günlüğe bağlan")) { day.openConnect() }
            Button(tr("Vazgeç"), role: .cancel) {}
        } message: {
            Text(tr("Kayıtlar kendi sunucunuzdaki günlüğe yazılır. Bu telefon henüz bir günlüğe bağlı değil."))
        }
        .sheet(isPresented: $adding, onDismiss: {
            guard let kind = chosen else { return }
            chosen = nil
            add(kind)
        }) {
            AddMenu(kinds: day.addKinds) { chosen = $0; adding = false } close: { adding = false }
        }
    }

    /// Giriş formunda yer kaplamaz: klavye açıkken alanlara yer kalır, ayarlar formun başlığındadır.
    private var tools: some View {
        VStack(spacing: 0) {
            // Canlı ekranda bu düğmeler üst bölümün içindedir.
            if tab != .live, !day.signedOut {
                HStack(spacing: 8) {
                    Spacer(minLength: 0)
                    ToolButton(symbol: "phone", title: tr("Acil yardım")) { helping = true }
                    ToolButton(symbol: "mic", title: tr("Sesli komut")) { listening = true }
                    ToolButton(symbol: "slider.horizontal.3", title: tr("Ayarlar")) { settings = true }
                }
                .frame(maxWidth: 640)
                .padding(.horizontal, 20)
                .padding(.vertical, 6)
            }
        }
        .frame(maxWidth: .infinity)
        .background(barColor)
        .sheet(isPresented: $settings) { SettingsSheet(day: day, openDiary: { settings = false; tab = .daily }) { settings = false } }
        .background {
            // Günlüğe girilmemişse arama yapılamaz; numara ve harita yine görünür.
            Color.clear.sheet(isPresented: $helping) { HelpSheet(day: day.needsConnection || day.signedOut ? nil : day) { helping = false } }
        }
        .background {
            // Aynı görünümde iki sheet, iOS 17'de birbirini bastırabilir.
            Color.clear.sheet(isPresented: $listening, onDismiss: {
                guard let next = said else { return }
                said = nil
                obey(next)
            }) {
                VoiceSheet(ask: ask, apply: {
                    if let reason = refusal($0) { return reason }
                    said = Said(command: $0, text: $1)
                    listening = false
                    return nil
                }) { listening = false }
            }
        }
    }

    /// Bağlı sensör varsa onun son ölçümü, yoksa günlükteki bugün.
    private func ask(_ question: VoiceCommand.Question) async -> String {
        if question == .glucose, live.signedIn, day.person == nil || export.isOn(live.export), let last = live.readings.last { return liveAnswer(last, now: .now) }
        if day.signedOut { return tr("Günlüğe giriş yapılmamış. Önce giriş yapın.") }
        if day.needsConnection { return tr("Önce Günlük sekmesinden kişisel günlüğe bağlanın.") }
        if !day.may(question == .insulin ? "insulin" : question == .carbs ? "meals" : "glucose") { return notShared() }
        guard let view = try? await day.request({ try await $0.day("today") }) else { return tr("Günlüğe ulaşılamadı. Bu, kayıt olmadığı anlamına gelmez.") }
        return [day.person, answer(question, view)].compactMap(\.self).joined(separator: ": ")
    }

    /// Komut uygulanamayacaksa nedeni.
    private func refusal(_ command: VoiceCommand) -> String? {
        let closed = tr("Bu bölüm sizinle paylaşılmadı.")
        switch command {
        case .entry(let entry): return day.problem(adding: entry)
        case .add where day.needsConnection: return tr("Önce Günlük sekmesinden kişisel günlüğe bağlanın.")
        case .add(let kind): return day.addKinds.contains(kind) ? nil : tr("Bu kayıt türünü ekleme izniniz yok.")
        case .ask: return day.may("dose") ? nil : tr("\"Şimdi ne yapmalı?\" sizinle paylaşılmadı.")
        case .go(let place):
            switch place {
            case .report: return shown.contains(.report) ? nil : closed
            case .care, .news: return shown.contains(.care) ? nil : closed
            case .tasks: return shown.contains(.care) && day.may("tasks") ? nil : closed
            case .sharing: return day.me != nil && day.may("sharing") ? nil : closed
            case .previous, .next: return day.may("history") ? nil : closed
            case .live, .diary, .today, .settings: return nil
            }
        case .refused(let why): return why.text
        case .help, .unknown: return tr("Bu komut anlaşılamadı. Örneklere bakıp yeniden deneyin.")
        }
    }

    private func obey(_ next: Said) {
        switch next.command {
        case .entry(let entry):
            day.add(entry, text: next.text)
            if let read = day.heard?.read { Talk.shared.say(read) }
        case .add(let kind): add(kind)
        case .ask:
            tab = .daily
            if !day.signedOut { day.advising = true }
        case .go(let place):
            switch place {
            case .live: tab = .live
            case .report: tab = .report
            case .care: tab = .care
            case .settings: settings = true
            case .diary: tab = .daily
            case .today: tab = .daily; day.load("today")
            case .previous: tab = .daily; day.step(-1)
            case .next: tab = .daily; day.step(1)
            case .tasks: tab = .care; tasks.open()
            case .news: tab = .care; news.open()
            case .sharing: tab = .daily; sharing.open()
            }
        case .refused, .help, .unknown: break
        }
    }

    /// Kişiyle paylaşılan sekmeler.
    private var shown: [Tab] {
        // Davetli kişinin izinleri sunucuya ulaşılınca öğrenilir; telefondaki kart o zamana kadar da açılabilsin.
        let care = day.seesCare || day.me == nil && OfflineCards.shared.on
        return [.live, .daily] + (day.seesReport ? [.report] : []) + (care ? [.care] : [])
    }

    private var sheetOpen: Bool { guide || adding || listening || settings || day.advising || day.connecting || day.draft != nil || care.form != nil || tasks.opened || sharing.opened || news.opened }

    /// Kaynak değişince, yeniden giriş kabul edilince veya uygulama öne gelince sorgulama yeniden başlar.
    private struct PollKey: Equatable { let connection: Int; let rejected: Bool; let active: Bool }

    /// Yeni veri gelince, kaydetme açılınca, günlüğe girilince veya uygulama öne gelince aktarım yeniden başlar.
    private struct ExportKey: Equatable {
        let data: Date?
        let connection: Int
        let on: Bool
        let pump: Int
        let pumpOn: Bool
        let diary: DiaryLogin?
        let me: Me?
        let signedOut: Bool
        let active: Bool
    }

    private func exportKey(_ data: Date?) -> ExportKey {
        ExportKey(data: data, connection: live.connection, on: export.isOn(live.export), pump: pump.connection, pumpOn: export.isOn(pump.export), diary: day.login, me: day.me, signedOut: day.signedOut,
                  active: scenePhase == .active)
    }

    /// Kayıt ekleyemeyen kişide nil.
    private var addButton: (() -> Void)? {
        if day.addKinds.isEmpty { return nil }
        return { if day.needsConnection { needsConnection = true } else { adding = true } }
    }

    /// Üstteki düğme satırı, altındaki ekranın üst bölümüyle aynı renktedir.
    /// Birden çok günlükte sensör, açık günlüğün sahibine ait olmayabilir; ölçümler o günlüğe yazılmıyorsa onun aralığı kullanılmaz.
    private var liveLimits: GlucoseLimits? {
        day.person == nil || export.isOn(live.export) ? day.liveLimits : .general
    }

    private var barColor: Color {
        switch tab {
        case .live: .clear
        case .daily where day.view != nil: DiaryHero.top
        case .report where !day.signedOut && !day.notConnected: ReportHero<EmptyView>.top
        default: Palette.background
        }
    }

    /// Canlı ekrandaki tek dokunuşluk kayıtlar; türü seçilmediyse "+" menüsü açılır.
    private var quickAdd: ((AddKind?) -> Void)? {
        guard let open = addButton else { return nil }
        return { kind in
            if let kind, !day.needsConnection, day.addKinds.contains(kind) { add(kind) } else { open() }
        }
    }

    /// "Şimdi ne yapmalı?" bugünün günlüğünü ve kişinin ayarlarını kullanır.
    private var askNow: (() -> Void)? {
        guard day.personal, !day.signedOut, day.may("dose") else { return nil }
        return { tab = .daily; day.advising = true }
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
    @Environment(\.bigButtons) private var big

    var body: some View {
        HStack(spacing: 0) {
            item(.live, tr("Canlı"), "waveform.path.ecg")
            item(.daily, tr("Günlük"), "list.bullet.rectangle.portrait")
            if let add {
                Button(action: add) {
                    Image(systemName: "plus")
                        .font(.system(size: 24, weight: .semibold))
                        .foregroundStyle(Palette.onAdd)
                        .frame(width: big ? 70 : 58, height: big ? 70 : 58)
                        .background(Palette.add, in: RoundedRectangle(cornerRadius: Corner.button, style: .continuous))
                }
                .buttonStyle(.plain)
                .accessibilityLabel(tr("Kayıt ekle"))
            }
            if shown.contains(.report) { item(.report, tr("Rapor"), "chart.bar") }
            if shown.contains(.care) { item(.care, tr("Bakım"), "cross.case") }
        }
        .frame(maxWidth: 640)
        .modifier(TabBarShape())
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
            .frame(maxWidth: .infinity)
            .tall(52)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(title)
        .accessibilityAddTraits(on ? .isSelected : [])
    }
}

/// Ufuk'ta yüzen hap, Kadran'da düz şerit, Damla'da üstü yuvarlak kat.
private struct TabBarShape: ViewModifier {
    @Environment(\.design) private var design

    func body(content: Content) -> some View {
        let _ = design
        switch Design.current {
        case .ufuk:
            content.padding(.horizontal, 10).padding(.vertical, 6)
                .background(Palette.surface, in: RoundedRectangle(cornerRadius: 36, style: .continuous))
                .outlined(36)
                .padding(.horizontal, 12).padding(.vertical, 6)
                .frame(maxWidth: .infinity)
                .background(Palette.background)
        case .kadran:
            content.padding(.horizontal, 16).padding(.vertical, 8)
                .frame(maxWidth: .infinity)
                .background(Palette.surface)
                .rowLine()
        case .damla:
            content.padding(.horizontal, 16).padding(.vertical, 8)
                .frame(maxWidth: .infinity)
                .background { UnevenRoundedRectangle(topLeadingRadius: 28, topTrailingRadius: 28, style: .continuous).fill(Palette.surface).ignoresSafeArea(edges: .bottom) }
                .background(Palette.background)
                .outlined(28)
        }
    }
}
