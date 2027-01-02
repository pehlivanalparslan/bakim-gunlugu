import BakimCore
import SwiftUI

/// Uygulama kapalıyken değerin nerede ve nasıl güncelleneceği.
struct LiveDisplay: View {
    let model: LiveModel
    let day: DayModel
    @State private var remote = RemoteUpdate.shared
    @State private var alerts = RemoteAlerts.shared
    @State private var watch = WatchLink.shared
    @State private var awake = StayAwake.shared
    @State private var isOn = LiveActivity.isOn
    @State private var large = LiveActivity.isLarge
    @State private var inCar = LiveActivity.isInCar
    @State private var badge = IconBadge.shared
    @State private var health = HealthGlucose.shared
    @State private var deleting = false
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        Page {
            VStack(alignment: .leading, spacing: 18) {
                SheetHeader(title: tr("Uygulama dışında göster"), closeLabel: tr("Kapat")) { dismiss() }
                VStack(alignment: .leading, spacing: 28) {
                    lockScreen
                    if StayAwake.available { background }
                    if watch.installed { appleWatch }
                    far
                    if AppleHealth.available { appleHealth }
                    limits
                }
                .padding(.horizontal, 20)
            }
        }
        .task { await badge.refresh() }
    }

    private var lockScreen: some View {
        VStack(alignment: .leading, spacing: 12) {
            Toggle(isOn: $isOn) {
                VStack(alignment: .leading) {
                    Text(tr("Kilit ekranında canlı göster")).type(.bodyStrong)
                    Text(tr("Dynamic Island ve StandBy'da da görünür")).type(.secondary).foregroundStyle(Palette.textMuted)
                }
            }
            .tint(Palette.accent)
            .card()
            .onChange(of: isOn) {
                LiveActivity.isOn = isOn
                Task { await model.present(canStart: true) }
            }
            if isOn, !LiveActivity.isAllowed {
                Notice { WarningText(tr("iPhone Ayarları'nda Bakım Günlüğü için Canlı Etkinlikler kapalı. Açmadan kilit ekranında görünmez.")) }
            }
            if isOn {
                Segments(label: tr("Kilit ekranında ne görünsün?"), options: [(false, tr("Değer ve grafik")), (true, tr("Büyük değer"))],
                         selection: Binding { large } set: { next in
                    large = next
                    LiveActivity.isLarge = next
                    Task { await model.present(canStart: true, restart: true) }
                })
                Toggle(isOn: $inCar) {
                    VStack(alignment: .leading) {
                        Text(tr("CarPlay ve Apple Watch'ta göster")).type(.bodyStrong)
                        Text(tr("iOS 26 ile araç ekranında, ayrıca saatin akıllı yığınında değer, yönü ve yaşı görünür. Araçtaki herkes görebilir. Kapalıyken orada \"Değer gizli\" yazar."))
                            .type(.secondary).foregroundStyle(Palette.textMuted)
                    }
                }
                .tint(Palette.accent)
                .card()
                .onChange(of: inCar) {
                    LiveActivity.isInCar = inCar
                    Task { await model.present(canStart: true, restart: true) }
                }
            }
            Toggle(isOn: Binding { badge.on } set: { on in Task { await badge.turn(on, model.readings.last) } }) {
                VStack(alignment: .leading) {
                    Text(tr("Uygulama simgesinde göster")).type(.bodyStrong)
                    Text(tr("Simgenin köşesinde son değer; 15 dakika yeni ölçüm gelmezse kalkar")).type(.secondary).foregroundStyle(Palette.textMuted)
                }
            }
            .tint(Palette.accent)
            .card()
            if badge.on, !badge.allowed { Notice { WarningText(tr("iPhone Ayarları'nda Bakım Günlüğü için bildirim işaretleri kapalı. Açmadan simgede görünmez.")) } }
            Text(tr("Telefona bakan herkes değeri görebilir. Ana ekrana eklemek için boş bir yere basılı tutup \"Canlı şeker\" bileşenini seçin."))
                .type(.secondary).foregroundStyle(Palette.textMuted)
        }
    }

    private var background: some View {
        VStack(alignment: .leading, spacing: 12) {
            Toggle(isOn: Binding { awake.on } set: { awake.turn($0) }) {
                VStack(alignment: .leading) {
                    Text(tr("Arka planda güncelle")).type(.bodyStrong)
                    Text(tr("Uygulama ekranda değilken de kaynağı okur; kilit ekranı, Dynamic Island ve uyarılar kendiliğinden yenilenir. Pil kullanımını artırır."))
                        .type(.secondary).foregroundStyle(Palette.textMuted)
                }
            }
            .tint(Palette.accent)
            .card()
            if awake.on, let last = awake.lastRead {
                Text(tr("Arka planda son okuma {0}", Calendar.current.isDateInToday(last) ? formatClock(last) : last.formatted(.dateTime.day().month().hour().minute().locale(Language.locale))))
                    .type(.secondary).foregroundStyle(Palette.textMuted)
            }
        }
    }

    @ViewBuilder
    private var far: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(tr("Sunucu üzerinden")).sectionTitle()
            Text(tr("Kişisel günlüğün çalıştığı bilgisayar kaynağı okur ve her yeni ölçümü kilit ekranına yollar. Bunun için kaynağın giriş bilgisi o bilgisayara gönderilir ve orada şifreli saklanır; değer, Apple'ın bildirim hizmetinden geçer. Bilgisayarın açık ve internete bağlı kalması gerekir."))
                .type(.secondary).foregroundStyle(Palette.textMuted)
            if #unavailable(iOS 18) {
                Notice { Text(tr("iOS 18 veya yenisi gerekir.")) }
            } else if let vendor = model.login?.vendor, !vendor.updatesRemotely, !remote.isOn {
                Notice { Text(tr("{0} uzaktan güncellenemez; giriş bilgisi sunucuya gönderilmez.", vendor.title)) }
            } else if day.personal || remote.isOn {
                Toggle(tr("Uzaktan güncelle"), isOn: Binding { remote.isOn } set: { on in Task { await remote.turn(on, model, day) } })
                    .type(.bodyStrong).tint(Palette.accent).disabled(remote.busy).card()
            } else {
                Notice { Text(tr("Önce Günlük sekmesinden kişisel günlüğe bağlanın.")) }
            }
            if RemoteAlerts.available {
                Toggle(isOn: Binding { alerts.on } set: { alerts.turn($0) }) {
                    VStack(alignment: .leading) {
                        Text(tr("Uyarıları ve haberleri sunucu da göndersin")).type(.bodyStrong)
                        Text(tr("Canlı sekmesinde açtığınız şeker uyarısı ve haberler, telefon uyanmasa da gelir. Uzaktan güncelleme de açık olmalıdır."))
                            .type(.secondary).foregroundStyle(Palette.textMuted)
                    }
                }
                .tint(Palette.accent).card()
                if let problem = alerts.problem { Notice { WarningText(problem) } }
            }
            if let vendor = model.login?.vendor, !vendor.updatesRemotely, remote.isOn {
                Notice { Text(tr("{0} uzaktan güncellenemez; giriş bilgisi sunucuya gönderilmez.", vendor.title)) }
            }
            if let problem = remote.problem { Notice { WarningText(problem) } }
        }
    }

    private var appleWatch: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(tr("Apple Watch")).sectionTitle()
            Toggle(isOn: Binding { watch.on } set: { watch.turn($0) }) {
                VStack(alignment: .leading) {
                    Text(tr("Saatteki uygulamada göster")).type(.bodyStrong)
                    Text(tr("Kaynağın girişi saate de kopyalanır; telefon yanınızda olmasa da saat kendi internetiyle okur. Kapatınca saatten silinir."))
                        .type(.secondary).foregroundStyle(Palette.textMuted)
                }
            }
            .tint(Palette.accent).disabled(!model.signedIn && !watch.on).card()
            Text(tr("Saat yüzüne eklemek için saat yüzüne basılı tutup Düzenle'yi, sonra \"Canlı şeker\"i seçin. Uyarı saate telefondaki bildirimle gelir."))
                .type(.secondary).foregroundStyle(Palette.textMuted)
        }
    }

    private var appleHealth: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(tr("Apple Sağlık")).sectionTitle()
            Text(tr("Yeni sensör ölçümlerini Sağlık uygulamasına da yazar. Sensörün kendi uygulaması zaten yazıyorsa aynı ölçüm iki kez görünür."))
                .type(.secondary).foregroundStyle(Palette.textMuted)
            Notice { WarningText(tr("Sağlık'taki kayıtlar bu telefonun sahibine ait sayılır. Başka birinin, örneğin çocuğunuzun şekerini izliyorsanız açmayın.")) }
            Toggle(tr("Şekeri Apple Sağlık'a yaz"), isOn: Binding { health.on } set: { on in if on { Task { await health.turnOn() } } else { health.turnOff() } })
                .type(.bodyStrong).tint(Palette.accent).disabled(health.busy || !model.signedIn).card()
            if let problem = health.problem { Notice { WarningText(problem) } }
            Button(tr("Yazılan ölçümleri Sağlık'tan sil")) { deleting = true }
                .buttonStyle(SecondaryButtonStyle())
                .disabled(health.busy)
                .confirmationDialog(tr("Bu uygulamanın yazdığı ölçümler silinsin mi?"), isPresented: $deleting, titleVisibility: .visible) {
                    Button(tr("Evet, sil"), role: .destructive) { Task { await health.deleteWritten() } }
                    Button(tr("Hayır, kalsın"), role: .cancel) {}
                } message: {
                    Text(tr("Yalnız Bakım Günlüğü'nün yazdığı şeker ölçümleri silinir. Günlükteki kayıtlar kalır."))
                }
        }
    }

    private var limits: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(tr("iPhone'un sınırları")).sectionTitle()
            Group {
                Text(tr("Arka planda güncelleme kapalıysa iPhone, uygulamayı ne zaman uyandıracağına kendi karar verir; değer gecikebilir. Açıkken de telefon görüşmesi güncellemeyi durdurabilir; uygulamayı açınca sürer. Ölçüm saati her zaman yazar, 15 dakikadan eski değer \"Güncel değil\" olur."))
                Text(tr("iPhone canlı göstergeyi 8 saat sonra durdurur; bildirim izni varsa 10 dakika önce sessiz bir bildirim gelir. Uygulamayı açınca süre baştan başlar. Kestirmeler uygulamasında \"Canlı şekeri yenile\" ile her gün belli saatlerde kendiliğinden yenilenmesini sağlayabilirsiniz."))
                Text(tr("Uygulamayı uygulama değiştiriciden yukarı kaydırıp kapatırsanız güncelleme durur."))
            }
            .type(.secondary).foregroundStyle(Palette.textMuted)
        }
    }
}
