import BakimCore
import SwiftUI

/// İlk açılış rehberinin ve bilerek geçilen adımların bu telefonda saklanan durumu.
@MainActor @Observable
final class Setup {
    static let shared = Setup()

    private(set) var guideSeen = UserDefaults.standard.bool(forKey: "rehber-goruldu")
    /// Kişi günlük kullanmayacağını söyledi; eksik diye hatırlatılmaz.
    private(set) var diarySkipped = UserDefaults.standard.bool(forKey: "gunluk-istenmiyor")

    /// Dozların cihazı: seçilen `KnownDevice.id`.
    var pumpDevice = UserDefaults.standard.string(forKey: "doz-cihazi") {
        didSet { UserDefaults.standard.set(pumpDevice, forKey: "doz-cihazi") }
    }
    var usesPen: Bool { pumpDevice == "pen" }

    func sawGuide() {
        guideSeen = true
        UserDefaults.standard.set(true, forKey: "rehber-goruldu")
    }

    func skipDiary(_ skip: Bool) {
        diarySkipped = skip
        UserDefaults.standard.set(skip, forKey: "gunluk-istenmiyor")
    }
}

extension LiveModel {
    func line(now: Date) -> SetupLine { sensorLine(login?.vendor, last: readings.last, loaded: loaded, error: error, now: now) }
}

/// Dozların geldiği bağlantı: ayrı bağlanan pompa, yoksa insülini de veren sensör kaynağı.
@MainActor func doses(_ live: LiveModel, _ pump: PumpModel) -> (any InsulinFeed)? {
    if pump.login != nil { return pump }
    return live.readsInsulin ? live : nil
}

@MainActor func pumpLine(_ live: LiveModel, _ pump: PumpModel, now: Date) -> SetupLine {
    let feed = doses(live, pump)
    return pumpLine(feed?.login?.vendor, log: feed?.insulin, readAt: feed?.insulinReadAt, error: feed?.insulinError, pen: Setup.shared.usesPen, now: now)
}

/// Bağlantının durumu: simge, ad ve ne olduğu. Renk tek başına anlam taşımaz.
struct SetupState: View {
    let title: String
    let line: SetupLine

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 12) {
            Image(systemName: symbol).font(.system(size: 20, weight: .semibold))
                .foregroundStyle(line.state == .working ? Palette.accent : line.state == .problem ? Palette.noticeText : Palette.textMuted)
                .frame(width: 24)
                .accessibilityLabel(line.state == .working ? tr("Hazır") : line.state == .problem ? tr("Sorun var") : tr("Eksik"))
            VStack(alignment: .leading, spacing: 2) {
                Text(title).type(.bodyStrong)
                Text(line.text).type(.secondary).foregroundStyle(Palette.textMuted)
            }
            Spacer(minLength: 0)
        }
        .accessibilityElement(children: .combine)
    }

    private var symbol: String {
        switch line.state {
        case .working: "checkmark.circle.fill"
        case .problem: "exclamationmark.triangle"
        case .missing: "circle.dashed"
        }
    }
}

/// Günlük bağlı değilken Günlük, Rapor ve Bakım sekmelerinde ne görüneceğini ve ne yapılacağını yazar.
struct NoDiary: View {
    let title: String
    let about: String
    let day: DayModel
    var openLive: (() -> Void)?

    var body: some View {
        Page {
            VStack(alignment: .leading, spacing: 16) {
                Text(title).type(.title).accessibilityAddTraits(.isHeader).frame(minHeight: 44)
                VStack(alignment: .leading, spacing: 12) {
                    Text(tr("Günlük bağlı değil")).type(.question).accessibilityAddTraits(.isHeader)
                    Text(about).type(.body)
                    Text(tr("Kayıtlar bir günlük sunucusunda durur ve bu telefon henüz birine bağlı değil.")).type(.body).foregroundStyle(Palette.textMuted)
                    Button(tr("Kişisel günlüğe bağlan")) { day.openConnect() }.buttonStyle(PrimaryButtonStyle()).padding(.top, 4)
                    if let openLive { Button(tr("Canlı şekere git"), action: openLive).buttonStyle(SecondaryButtonStyle()) }
                }
                .card()
                Text(tr("Canlı şeker, kilit ekranı ve şeker uyarısı günlük olmadan da çalışır."))
                    .type(.secondary).foregroundStyle(Palette.textMuted).padding(.horizontal, 4)
            }
            .padding(.horizontal, 20)
            .padding(.top, 20)
        }
    }
}

/// Cihaz seçilince verisinin buraya nasıl geleceği ve yapılacaklar.
struct DeviceHelp: View {
    let kinds: Set<DeviceKind>
    let connection: any SourceConnection
    /// Verinin şu an geldiği kaynak.
    let connected: Vendor?
    @Binding var chosen: String?
    @State private var vendor: Vendor?

    var body: some View {
        let devices = KnownDevice.all.filter { kinds.contains($0.kind) }
        let device = devices.first { $0.id == chosen }
        VStack(alignment: .leading, spacing: 12) {
            Text(tr("Ne kullanıyorsunuz?")).type(.bodyStrong).accessibilityHidden(true)
            Menu {
                Picker(tr("Cihaz"), selection: $chosen) {
                    ForEach(devices) { Text($0.title).tag(Optional($0.id)) }
                }
            } label: {
                HStack {
                    Text(device?.title ?? tr("Seçin")).type(.body).foregroundStyle(device == nil ? Palette.textMuted : Palette.text)
                    Spacer(minLength: 12)
                    Image(systemName: "chevron.up.chevron.down").foregroundStyle(Palette.textMuted).accessibilityHidden(true)
                }
                .padding(.horizontal, 16)
                .tall(52)
                .outlined(Corner.control)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(tr("Cihaz"))
            .accessibilityValue(device?.title ?? tr("Seçin"))
            if let device {
                if let note = device.note { small(note) }
                ForEach(device.routes, id: \.self) { steps($0) }
            }
        }
        .sheet(isPresented: Binding { vendor != nil } set: { if !$0 { vendor = nil } }) { SourceSignIn(model: connection, first: vendor) }
    }

    private func steps(_ route: DataRoute) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(route.title).type(.bodyStrong).accessibilityAddTraits(.isHeader)
            Text(route.arrives).type(.body)
            if route.untried { small(tr("Bu yol gerçek bir hesapla henüz denenmedi.")) }
            ForEach(Array(route.steps.enumerated()), id: \.offset) { small("\($0.offset + 1). \($0.element)") }
            if let next = route.vendor {
                if next == connected { small(tr("{0} zaten bağlı.", next.title)) }
                else { Button(tr("{0} ile bağlan", next.title)) { vendor = next }.buttonStyle(SecondaryButtonStyle()) }
            }
        }
        .padding(.top, 12)
        .rowLine()
    }

    private func small(_ text: String) -> some View { Text(text).type(.secondary).foregroundStyle(Palette.textMuted) }
}

/// Pompa, Loop veya kalem kullananın dozlarının günlüğe nasıl geleceği.
struct PumpHelp: View {
    let live: LiveModel
    let pump: PumpModel

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            DeviceHelp(kinds: [.pump, .app, .pen], connection: pump, connected: doses(live, pump)?.login?.vendor, chosen: Binding { Setup.shared.pumpDevice } set: { Setup.shared.pumpDevice = $0 })
            Text(tr("Dozlar günlükte durur; yazmak için günlüğün bağlı olması gerekir. Kendiliğinden gelen dozu elle yazmayın; iki kez sayılabilir. Uygulama pompaya komut göndermez."))
                .type(.secondary).foregroundStyle(Palette.textMuted)
        }
    }
}

/// Kilit ekranı ve şeker uyarısı; iOS'un izin istediği iki yer.
struct PhoneSetup: View {
    let live: LiveModel
    @State private var isOn = LiveActivity.isOn
    @State private var allowed = LiveActivity.isAllowed
    private let alerts = GlucoseAlerts.shared
    @Environment(\.openURL) private var openURL
    @Environment(\.scenePhase) private var scenePhase

    init(live: LiveModel) { self.live = live }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            VStack(alignment: .leading, spacing: 12) {
                Toggle(isOn: $isOn) {
                    VStack(alignment: .leading) {
                        Text(tr("Kilit ekranında canlı göster")).type(.bodyStrong)
                        Text(tr("Değer uygulama ekranda değilken de yenilenir. Telefona bakan herkes görebilir.")).type(.secondary).foregroundStyle(Palette.textMuted)
                    }
                }
                .tint(Palette.accent)
                .onChange(of: isOn) {
                    LiveActivity.isOn = isOn
                    Task { await live.present(canStart: true) }
                }
                if isOn, !allowed {
                    Notice { WarningText(tr("iPhone Ayarları'nda Bakım Günlüğü için Canlı Etkinlikler kapalı. Açmadan kilit ekranında görünmez.")) }
                    Button(tr("iPhone Ayarları'nı aç")) { if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) } }.buttonStyle(SecondaryButtonStyle())
                } else if isOn {
                    Text(tr("Değer kilit ekranında ilk göründüğünde iPhone izin sorar; izin verin. Uygulamayı yukarı kaydırıp kapatırsanız güncelleme durur."))
                        .type(.secondary).foregroundStyle(Palette.textMuted)
                }
            }
            .card()
            VStack(alignment: .leading, spacing: 12) {
                Text(tr("Şeker uyarısı")).type(.bodyStrong)
                Text(tr("Şeker düşükken veya düşmek üzereyken bildirim gelir. Kaçabilir; sensörün kendi alarmını açık bırakın.")).type(.secondary).foregroundStyle(Palette.textMuted)
                if !alerts.on {
                    Button(tr("Bildirimlere izin ver ve uyarıyı aç")) { Task { await alerts.turnOn(live.readings) } }.buttonStyle(SecondaryButtonStyle())
                } else if alerts.phone.allowed {
                    Label(tr("Uyarı açık. Sınırları Canlı sekmesinden değiştirebilirsiniz."), systemImage: "checkmark.circle.fill").type(.body)
                } else {
                    Notice { WarningText(tr("Bildirim izni kapalı; uyarı gelmez.")) }
                    Button(tr("Bildirim ayarlarını aç")) { if let url = URL(string: UIApplication.openNotificationSettingsURLString) { openURL(url) } }.buttonStyle(SecondaryButtonStyle())
                }
            }
            .card()
        }
        // Ayarlardan dönünce izinler yeniden okunur.
        .task(id: scenePhase) {
            guard scenePhase == .active else { return }
            allowed = LiveActivity.isAllowed
            await alerts.refresh()
        }
    }
}

extension View {
    /// Ayarlardan ve rehberden açılan ekranlar bağlanma formunu kendileri gösterir; ana ekran örtülüyken pencere açamaz.
    func connectsDiary(_ day: DayModel, in place: ConnectPlace) -> some View {
        sheet(isPresented: Binding { day.connectPlace == place } set: { if !$0 { day.closeConnect() } }) { DiarySignIn(model: day, connecting: true) }
    }
}

/// Sensör, pompa ve günlük: her birinin durumu ve tek düğmesi.
struct DevicesScreen: View {
    let live: LiveModel
    let pump: PumpModel
    let day: DayModel
    /// Oturum kapalıysa giriş formunun olduğu Günlük sekmesini açar.
    let openDiary: () -> Void
    private let setup = Setup.shared
    @State private var source = false
    @State private var pumpForm = false
    @State private var sensorHelp = false
    @State private var pumpHelp = false
    @State private var sensorDevice: String?
    @Environment(\.dismiss) private var dismiss

    init(live: LiveModel, pump: PumpModel, day: DayModel, openDiary: @escaping () -> Void) {
        self.live = live
        self.pump = pump
        self.day = day
        self.openDiary = openDiary
    }

    var body: some View {
        TimelineView(.periodic(from: .now, by: 30)) { context in
            Page {
                VStack(alignment: .leading, spacing: 18) {
                    SheetHeader(title: tr("Cihazlarım"), closeLabel: tr("Kapat")) { dismiss() }
                    VStack(alignment: .leading, spacing: 12) {
                        let sensor = live.line(now: context.date), doses = pumpLine(live, pump, now: context.date)
                        VStack(alignment: .leading, spacing: 12) {
                            SetupState(title: named(tr("Sensör"), live.login?.vendor.title), line: sensor)
                            Button(sensor.state == .missing ? tr("Sensörü bağla") : live.error?.needsSignIn == true ? tr("Yeniden giriş yap") : tr("Sensörü değiştir")) { source = true }
                                .buttonStyle(SecondaryButtonStyle())
                                .sheet(isPresented: $source) { SourceSignIn(model: live) }
                            Button(sensorHelp ? tr("Açıklamayı gizle") : tr("Sensörüm nasıl bağlanır?")) { sensorHelp.toggle() }.buttonStyle(SecondaryButtonStyle())
                            if sensorHelp { DeviceHelp(kinds: [.sensor], connection: live, connected: live.login?.vendor, chosen: $sensorDevice) }
                        }
                        .card()
                        VStack(alignment: .leading, spacing: 12) {
                            SetupState(title: pump.login.map { "\(tr("Pompa")): \($0.vendor.title)" } ?? tr("Pompa, Loop veya kalem"), line: doses)
                            if pump.login != nil {
                                Button(pump.error?.needsSignIn == true ? tr("Yeniden giriş yap") : tr("Pompayı değiştir veya bağlantıyı kes")) { pumpForm = true }
                                    .buttonStyle(SecondaryButtonStyle())
                                    .sheet(isPresented: $pumpForm) { SourceSignIn(model: pump) }
                            }
                            Button(pumpHelp ? tr("Açıklamayı gizle") : tr("Nasıl bağlanır?")) { pumpHelp.toggle() }.buttonStyle(SecondaryButtonStyle())
                            if pumpHelp { PumpHelp(live: live, pump: pump) }
                        }
                        .card()
                        VStack(alignment: .leading, spacing: 12) {
                            SetupState(title: tr("Günlük"), line: day.line)
                            if day.personal {
                                Button(day.signedOut ? tr("Giriş yap") : tr("Günlüğü aç")) { dismiss(); openDiary() }.buttonStyle(SecondaryButtonStyle())
                            } else {
                                Button(tr("Kişisel günlüğe bağlan")) { day.openConnect(in: .setup) }.buttonStyle(SecondaryButtonStyle())
                                Toggle(tr("Bağlanmadığını Canlı ekranında hatırlat"), isOn: Binding { !setup.diarySkipped } set: { setup.skipDiary(!$0) }).type(.body).tint(Palette.accent)
                            }
                        }
                        .card()
                        Text(tr("Kilit ekranı ve bildirimler")).sectionTitle().padding(.top, 8)
                        PhoneSetup(live: live)
                    }
                    .padding(.horizontal, 20)
                }
            }
        }
        .background { Color.clear.connectsDiary(day, in: .setup) }
        // Davet sayfası bu pencerenin altında kalmasın.
        .onChange(of: day.invitation) { if day.invitation != nil, !day.connecting { dismiss() } }
    }

    private func named(_ kind: String, _ name: String?) -> String { name.map { "\(kind): \($0)" } ?? kind }
}
