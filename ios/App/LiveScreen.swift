import BakimCore
import SwiftUI

struct LiveScreen: View {
    @Bindable var model: LiveModel
    let day: DayModel
    let export: DiaryExport
    let pump: PumpModel
    let attention: AttentionModel
    let openDiary: () -> Void
    let voice: () -> Void
    let settings: () -> Void
    let help: () -> Void
    let add: ((AddKind?) -> Void)?
    let ask: (() -> Void)?
    @State private var showDevices = false
    @State private var lockAllowed = LiveActivity.isAllowed
    @Environment(\.scenePhase) private var scenePhase
    @State private var showSignIn = false
    @State private var showDisplay = false
    @State private var showNight = false
    @State private var refreshing = false

    var body: some View {
        NavigationStack {
            Group {
                if let login = model.login { live(login) } else { welcome }
            }
            .toolbar(.hidden, for: .navigationBar)
        }
        .sheet(isPresented: $showSignIn) { SourceSignIn(model: model) }
        .sheet(isPresented: $showDisplay) { LiveDisplay(model: model, day: day) }
        .sheet(isPresented: $showDevices) { DevicesScreen(live: model, pump: pump, day: day, openDiary: openDiary) }
        .task(id: scenePhase) {
            guard scenePhase == .active else { return }
            lockAllowed = LiveActivity.isAllowed
            await GlucoseAlerts.shared.refresh()
        }
        .fullScreenCover(isPresented: $showNight) { NightScreen(model: model) }
    }

    private var title: some View { Text(tr("Canlı şeker")).type(.title).accessibilityAddTraits(.isHeader) }

    private var welcome: some View {
        Page {
            VStack(alignment: .leading, spacing: 20) {
                HStack(spacing: 8) {
                    title
                    Spacer(minLength: 0)
                    tools
                }
                Image(systemName: "sensor.tag.radiowaves.forward")
                    .font(.system(size: 34)).foregroundStyle(Palette.accent)
                    .frame(width: 76, height: 76)
                    .background(Palette.accentSoft, in: RoundedRectangle(cornerRadius: Corner.card, style: .continuous))
                    .padding(.top, 40)
                    .accessibilityHidden(true)
                Text(tr("Sensör bağlı değil")).type(.question).accessibilityAddTraits(.isHeader)
                Text(tr("Şeker değerini burada ve kilit ekranında görmek için sensörünüzün markasını seçip giriş yapın. Hangi hesabın gerektiği sonraki ekranda yazar."))
                    .type(.body).foregroundStyle(Palette.textMuted)
                Button(tr("Sensörü bağla")) { showSignIn = true }.buttonStyle(PrimaryButtonStyle()).padding(.top, 8)
                PumpSection(pump: pump, export: export, now: .now).padding(.top, 12)
                Button(tr("Cihazlarım")) { showDevices = true }.buttonStyle(SecondaryButtonStyle())
            }
            .padding(.horizontal, 20)
            .padding(.top, 8)
        }
    }

    private func live(_ login: SourceLogin) -> some View {
        // Ölçümün yaşı, yeni veri gelmese de ilerler.
        TimelineView(.periodic(from: .now, by: 15)) { context in
            Page(top: LiveColors(LiveTone(model.readings.last, now: context.date)).back) {
                hero(login, now: context.date)
            } content: {
                VStack(alignment: .leading, spacing: 16) {
                    if let error = model.error { problem(error, login.vendor) }
                    if !gaps.isEmpty { LinkCard(title: tr("Kurulumda eksik var"), note: gaps.joined(separator: " ")) { showDevices = true } }
                    Button(tr("Gece ekranı")) { showNight = true }.buttonStyle(SecondaryButtonStyle())
                    if !model.readings.isEmpty { chart(login.vendor, now: context.date).card() }
                    if model.readsLoop { LoopCard(model: model, vendor: login.vendor, now: context.date) }
                    // Pompa ayrıca bağlıysa insülin yalnız oradan gösterilir.
                    if model.readsInsulin, pump.login == nil {
                        InsulinSummary(feed: model, vendor: login.vendor, now: context.date)
                    }
                    PumpSection(pump: pump, export: export, now: context.date)
                    AttentionCard(model: attention, day: day)
                    GlucoseAlertsCard(readings: model.readings, now: context.date)
                    saving(login)
                    source(login)
                }
                .padding(.horizontal, 16)
                .padding(.top, 16)
            }
            .refreshable { await refresh() }
        }
    }

    private func refresh() async {
        async let doses: Void = pump.refresh()
        await model.refresh()
        await doses
    }

    private var gaps: [String] {
        let alerts = GlucoseAlerts.shared
        return setupGaps(sensor: model.signedIn, lockScreenBlocked: LiveActivity.isOn && !lockAllowed, alertsBlocked: alerts.on && !alerts.phone.allowed,
                         diary: day.line, diarySkipped: Setup.shared.diarySkipped)
    }

    private func problem(_ error: SourceError, _ vendor: Vendor) -> some View {
        Notice {
            VStack(alignment: .leading, spacing: 12) {
                WarningText(error.text(vendor))
                if error.needsSignIn {
                    Button(tr("Yeniden giriş yap")) { showSignIn = true }.buttonStyle(PrimaryButtonStyle())
                }
            }
        }
    }

    private func hero(_ login: SourceLogin, now: Date) -> some View {
        // Hesap birden çok kişiyi takip edebilir; değerin kime ait olduğu yanında yazar.
        LiveHero(source: [login.vendor.title, model.person].compactMap { $0 }.joined(separator: " · "), readings: model.readings,
                 // Ölçümler açık günlüğe yazılmıyorsa sensör başka birinin olabilir; onun toplamları yanına konmaz.
                 facts: day.person == nil || export.isOn(model.export) ? liveFacts(day.view, personal: day.personal, now: now) : [], missing: missing(login.vendor), now: now, add: add, ask: ask) {
            SquareButton(symbol: "arrow.clockwise", label: tr("Yenile")) {
                refreshing = true
                Task {
                    await refresh()
                    refreshing = false
                }
            }
            .disabled(refreshing)
            tools
        }
    }

    private func missing(_ vendor: Vendor) -> String? {
        if model.loaded { return tr("Son {0} saatte ölçüm yok. {1}", vendor.historyHours, vendor.emptyNote) }
        return model.error == nil ? nil : tr("Veri yok")
    }

    /// Acil yardım, sesli komut ve ayarlar.
    @ViewBuilder
    private var tools: some View {
        SquareButton(symbol: "phone", label: tr("Acil yardım"), action: help)
        SquareButton(symbol: "mic", label: tr("Sesli komut"), action: voice)
        SquareButton(symbol: "slider.horizontal.3", label: tr("Ayarlar"), action: settings)
    }

    private func chart(_ vendor: Vendor, now: Date) -> some View {
        // Bitiş 5 dakikaya yuvarlanır; eksen her yenilemede kıpırdamaz.
        let end = Date(timeIntervalSince1970: (now.timeIntervalSince1970 / 300).rounded(.up) * 300)
        let points = model.readings.map {
            GlucoseChart.Point(id: "\($0.time.timeIntervalSince1970)", time: $0.time, value: $0.mgdl, text: $0.valueText, sensor: true)
        }
        return GlucoseChart(title: tr("Son {0} saat", vendor.historyHours), idle: "", points: points,
                            marksLatest: model.readings.last?.isStale(now: now) == false, limits: .current,
                            start: end.addingTimeInterval(-Double(vendor.historyHours) * 3600), end: end, zone: .current)
            // Kaynak değişince grafik yeniden en yeni ölçümde açılır.
            .id(model.connection)
    }

    /// Rapor, kişisel günlükte saklanan ölçümlerden çıkar; kaynaklar yalnız son saatleri verir.
    private func saving(_ login: SourceLogin) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Toggle(tr("Verileri kişisel günlüğe kaydet"), isOn: Binding { export.isOn(model.export) } set: { on in
                model.updateExport(login) { export.choose(on, &$0) }
            })
            .type(.bodyStrong)
            .disabled(!export.possible)
            Text(export.status(model.export)).type(.secondary).foregroundStyle(Palette.textMuted)
            if !day.personal { Button(tr("Kişisel günlüğe bağlan")) { day.openConnect() }.buttonStyle(SecondaryButtonStyle()) }
            if pump.login == nil, let problem = export.insulinProblem(model.export) {
                Text(problem).type(.secondary).foregroundStyle(Palette.textMuted)
            }
        }
        .card()
    }

    private func source(_ login: SourceLogin) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            row("link", login.vendor.title, tr("Kaynağı değiştir veya bağlantıyı kes")) { showSignIn = true }
            row("sensor.tag.radiowaves.forward", tr("Cihazlarım"), tr("Sensör, pompa ve günlük: durumu ve bağlantısı")) { showDevices = true }
            row("lock.iphone", tr("Uygulama dışında göster"), tr("Kilit ekranı, Dynamic Island ve kendiliğinden güncelleme")) { showDisplay = true }
            Text(tr("Sensör alarmının yerine geçmez. Sensörün kendi uygulamasını ve takip uygulamasını açık tutun; tedavi kararı için oradaki değere bakın."))
                .type(.secondary).foregroundStyle(Palette.textMuted).padding(.horizontal, 4)
        }
    }

    private func row(_ symbol: String, _ title: String, _ note: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 14) {
                Image(systemName: symbol).font(.system(size: 18, weight: .semibold)).foregroundStyle(Palette.accent).frame(width: 24)
                VStack(alignment: .leading) {
                    Text(title).type(.bodyStrong)
                    Text(note).type(.secondary).foregroundStyle(Palette.textMuted)
                }
                .multilineTextAlignment(.leading)
                Spacer(minLength: 0)
                Image(systemName: "chevron.right").font(.system(size: 14, weight: .semibold)).foregroundStyle(Palette.textMuted)
            }
            .padding(.vertical, 12)
            .padding(.horizontal, 16)
            .frame(minHeight: 68)
            .background(Palette.surface, in: RoundedRectangle(cornerRadius: Corner.row, style: .continuous))
            .outlined(Corner.row)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}
