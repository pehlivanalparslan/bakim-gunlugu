import BakimCore
import SwiftUI

struct LiveScreen: View {
    @Bindable var model: LiveModel
    let day: DayModel
    let export: DiaryExport
    let pump: PumpModel
    let attention: AttentionModel
    let openDiary: () -> Void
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
                title.frame(minHeight: 44)
                Image(systemName: "sensor.tag.radiowaves.forward")
                    .font(.system(size: 34)).foregroundStyle(Palette.accent)
                    .frame(width: 76, height: 76)
                    .background(Palette.accentSoft, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
                    .padding(.top, 60)
                    .accessibilityHidden(true)
                Text(tr("Sensör bağlı değil")).type(.question).accessibilityAddTraits(.isHeader)
                Text(tr("Şeker değerini burada ve kilit ekranında görmek için sensörünüzün markasını seçip giriş yapın. Hangi hesabın gerektiği sonraki ekranda yazar."))
                    .type(.body).foregroundStyle(Palette.textMuted)
                Button(tr("Sensörü bağla")) { showSignIn = true }.buttonStyle(PrimaryButtonStyle()).padding(.top, 8)
                PumpSection(pump: pump, export: export, now: .now).padding(.top, 12)
                Button(tr("Cihazlarım")) { showDevices = true }.buttonStyle(SecondaryButtonStyle())
            }
            .padding(.horizontal, 20)
            .padding(.top, 20)
        }
    }

    private func live(_ login: SourceLogin) -> some View {
        // Ölçümün yaşı, yeni veri gelmese de ilerler.
        TimelineView(.periodic(from: .now, by: 15)) { context in
            Page {
                VStack(alignment: .leading, spacing: 28) {
                    HStack {
                        title
                        Spacer()
                        SquareButton(symbol: "arrow.clockwise", label: tr("Yenile")) {
                            refreshing = true
                            Task {
                                await refresh()
                                refreshing = false
                            }
                        }
                        .disabled(refreshing)
                    }
                    latest(login, now: context.date)
                    if let error = model.error { problem(error, login.vendor) }
                    if !gaps.isEmpty { LinkCard(title: tr("Kurulumda eksik var"), note: gaps.joined(separator: " ")) { showDevices = true } }
                    Button(tr("Gece ekranı")) { showNight = true }.buttonStyle(SecondaryButtonStyle())
                    if !model.readings.isEmpty { chart(login.vendor, now: context.date) }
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
                .padding(.horizontal, 20)
                .padding(.top, 20)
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

    @ViewBuilder
    private func latest(_ login: SourceLogin, now: Date) -> some View {
        if let last = model.readings.last {
            let stale = last.isStale(now: now)
            VStack(alignment: .leading, spacing: 20) {
                LatestValue(reading: last, stale: stale, now: now)
                // Hesap birden çok kişiyi takip edebilir; değerin kime ait olduğu yanında yazar.
                if let person = model.person {
                    Text("\(login.vendor.title) · \(person)").type(.bodyStrong)
                }
                if stale { Notice { WarningText(staleText(last, now: now)) } }
            }
        } else if model.loaded {
            Text(tr("Son {0} saatte ölçüm yok. {1}", login.vendor.historyHours, login.vendor.emptyNote)).type(.body)
        } else if model.error == nil {
            ProgressView(tr("Yükleniyor…"))
        } else {
            Text(tr("Veri yok")).type(.question)
        }
    }

    private func chart(_ vendor: Vendor, now: Date) -> some View {
        // Bitiş 5 dakikaya yuvarlanır; eksen her yenilemede kıpırdamaz.
        let end = Date(timeIntervalSince1970: (now.timeIntervalSince1970 / 300).rounded(.up) * 300)
        let points = model.readings.map {
            GlucoseChart.Point(id: "\($0.time.timeIntervalSince1970)", time: $0.time, value: $0.mgdl, text: $0.valueText, sensor: true)
        }
        return GlucoseChart(title: tr("Son {0} saat", vendor.historyHours), idle: "", points: points,
                            marksLatest: model.readings.last?.isStale(now: now) == false,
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
            .background(Palette.surface, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
            .outlined(18)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

func staleText(_ reading: GlucoseReading, now: Date) -> String {
    let age = reading.ageMinutes(now: now)
    return age > 0
        ? tr("{0} yeni ölçüm gelmedi. Şu anki değer için sensörün kendi uygulamasına bakın.", formatDuration(age))
        : tr("Ölçümün saati telefonun saatinden ileride. Telefonun saatini kontrol edin; şu anki değer için sensörün kendi uygulamasına bakın.")
}

/// Büyük değer, yönü ve yaşı. Eski ölçüm küçülür, soluklaşır ve yön oku kalkar.
private struct LatestValue: View {
    let reading: GlucoseReading
    let stale: Bool
    let now: Date

    private var measurable: Bool { (40...400).contains(reading.mgdl) }
    private var trend: GlucoseReading.Trend? { stale ? nil : reading.trend }

    var body: some View {
        VStack(alignment: .leading, spacing: 20) {
            HStack(alignment: .bottom, spacing: 18) {
                Text(measurable ? "\(reading.mgdl)" : reading.mgdl < 40 ? tr("DÜŞÜK") : tr("YÜKSEK"))
                    .type(stale || !measurable ? .liveValueStale : .liveValue)
                    .tracking(stale || !measurable ? -2 : -5)
                    .lineLimit(1)
                    .minimumScaleFactor(0.5)
                    .foregroundStyle(stale ? Palette.textMuted : Palette.text)
                VStack(alignment: .leading, spacing: 8) {
                    if let trend { arrow(trend) }
                    Text(unit).type(TypeStyle(size: 17)).foregroundStyle(Palette.textMuted)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .padding(.bottom, stale || !measurable ? 14 : 22)
                .layoutPriority(1)
            }
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 10) { age }
                VStack(alignment: .leading, spacing: 6) { age }
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(spoken)
    }

    private var unit: String {
        let base = measurable ? "mg/dL" : reading.mgdl < 40 ? tr("40 mg/dL altı") : tr("400 mg/dL üstü")
        return base + (trend.map { ",\n\($0.spoken)" } ?? "")
    }

    private func arrow(_ trend: GlucoseReading.Trend) -> some View {
        HStack(spacing: 0) { ForEach(Array(trend.symbols.enumerated()), id: \.offset) { Image(systemName: $1) } }
            .font(.system(size: trend.symbols.count > 1 ? 19 : 25, weight: .bold))
            .foregroundStyle(Palette.onAccent)
            .frame(width: 52, height: 52)
            .background(Palette.accent, in: Circle())
    }

    @ViewBuilder
    private var age: some View {
        HStack(spacing: 4) {
            ForEach(0..<3, id: \.self) { index in
                let full = index < reading.freshDots(now: now)
                Circle().fill(full ? Palette.glucose : .clear)
                    .strokeBorder(stale ? Palette.textMuted : Palette.glucose, lineWidth: 2)
                    .frame(width: 9, height: 9)
            }
        }
        let passed = formatAge(reading.ageMinutes(now: now)), clock = formatClock(reading.time)
        Text(stale ? tr("Güncel değil") : passed).type(.bodyStrong)
        Text(stale ? "\(clock) · \(passed)" : tr("Ölçüm {0}", clock)).type(.body).foregroundStyle(Palette.textMuted)
    }

    private var spoken: String {
        [stale ? tr("Güncel değil") : nil, reading.valueText, trend?.spoken, formatAge(reading.ageMinutes(now: now)),
         tr("ölçüm saati {0}", formatClock(reading.time))].compactMap { $0 }.joined(separator: ", ")
    }
}
