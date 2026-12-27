import BakimCore
import SwiftUI

/// İlk açılış rehberinin ve bilerek geçilen adımların bu telefonda saklanan durumu.
@MainActor @Observable
final class Setup {
    static let shared = Setup()

    private(set) var guideSeen = UserDefaults.standard.bool(forKey: "rehber-goruldu")
    /// Kişi günlük kullanmayacağını söyledi; eksik diye hatırlatılmaz.
    private(set) var diarySkipped = UserDefaults.standard.bool(forKey: "gunluk-istenmiyor")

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
    func pump(now: Date) -> SetupLine { pumpLine(readsInsulin ? login?.vendor : nil, readAt: insulinReadAt, error: insulinError, now: now) }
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

/// Pompa, Loop veya kalem kullananın dozlarının günlüğe nasıl geleceği. Yalnız bugün çalışan yolları yazar.
struct PumpHelp: View {
    let live: LiveModel
    let connect: () -> Void
    @State private var kind = Kind.pump

    private enum Kind { case pump, loop, pen }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(tr("Ne kullanıyorsunuz?")).type(.bodyStrong).accessibilityHidden(true)
            Segments(label: tr("Ne kullanıyorsunuz?"), options: [(.pump, tr("Pompa")), (.loop, tr("Loop")), (.pen, tr("Kalem"))], selection: $kind)
            switch kind {
            case .pump:
                Text(tr("Pompanın verisi Nightscout sitenize gidiyorsa dozlar oradan kendiliğinden gelir. Gitmiyorsa dozları \"+\" düğmesinden İnsülin'i seçerek yazın."))
                nightscout
            case .loop:
                Text(tr("Loop, Trio, iAPS ve AndroidAPS dozlarını Nightscout'a yazabilir. Kullandığınız uygulamanın ayarlarında Nightscout'u açın, sonra burada kaynak olarak Nightscout'u seçin."))
                nightscout
            case .pen:
                Text(tr("Kalemle yapılan dozu \"+\" düğmesinden İnsülin'i seçerek yazın."))
            }
            Text(tr("Dozlar günlükte durur; yazmak için günlüğün bağlı olması gerekir. Kendiliğinden gelen dozu elle yazmayın; iki kez sayılabilir. Uygulama pompaya komut göndermez."))
                .type(.secondary).foregroundStyle(Palette.textMuted)
        }
        .type(.body)
    }

    @ViewBuilder
    private var nightscout: some View {
        if live.readsInsulin {
            Text(tr("Nightscout zaten bağlı.")).type(.secondary).foregroundStyle(Palette.textMuted)
        } else {
            if live.signedIn { Text(tr("Şimdilik tek kaynak seçilebilir: Nightscout'u seçerseniz şeker de oradan okunur.")).type(.secondary).foregroundStyle(Palette.textMuted) }
            Button(tr("Nightscout'u bağla"), action: connect).buttonStyle(SecondaryButtonStyle())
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
    let day: DayModel
    /// Oturum kapalıysa giriş formunun olduğu Günlük sekmesini açar.
    let openDiary: () -> Void
    private let setup = Setup.shared
    @State private var source = false
    @State private var pump = false
    @Environment(\.dismiss) private var dismiss

    init(live: LiveModel, day: DayModel, openDiary: @escaping () -> Void) {
        self.live = live
        self.day = day
        self.openDiary = openDiary
    }

    var body: some View {
        TimelineView(.periodic(from: .now, by: 30)) { context in
            Page {
                VStack(alignment: .leading, spacing: 18) {
                    SheetHeader(title: tr("Cihazlarım"), closeLabel: tr("Kapat")) { dismiss() }
                    VStack(alignment: .leading, spacing: 12) {
                        let sensor = live.line(now: context.date), doses = live.pump(now: context.date)
                        VStack(alignment: .leading, spacing: 12) {
                            SetupState(title: named(tr("Sensör"), live.login?.vendor.title), line: sensor)
                            Button(sensor.state == .missing ? tr("Sensörü bağla") : live.error?.needsSignIn == true ? tr("Yeniden giriş yap") : tr("Sensörü değiştir")) { source = true }
                                .buttonStyle(SecondaryButtonStyle())
                        }
                        .card()
                        VStack(alignment: .leading, spacing: 12) {
                            SetupState(title: tr("Pompa, Loop veya kalem"), line: doses)
                            Button(pump ? tr("Açıklamayı gizle") : tr("Nasıl bağlanır?")) { pump.toggle() }.buttonStyle(SecondaryButtonStyle())
                            if pump { PumpHelp(live: live) { source = true } }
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
        .sheet(isPresented: $source) { SourceSignIn(model: live) }
        .background { Color.clear.connectsDiary(day, in: .setup) }
    }

    private func named(_ kind: String, _ name: String?) -> String { name.map { "\(kind): \($0)" } ?? kind }
}
