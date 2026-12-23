import BakimCore
import SwiftUI

/// Uygulama kapalıyken değerin nerede ve nasıl güncelleneceği.
struct LiveDisplay: View {
    let model: LiveModel
    let day: DayModel
    @State private var remote = RemoteUpdate.shared
    @State private var wake = SensorWake.shared
    @State private var isOn = LiveActivity.isOn
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        Page {
            VStack(alignment: .leading, spacing: 18) {
                SheetHeader(title: "Uygulama dışında göster", closeLabel: "Kapat") { dismiss() }
                VStack(alignment: .leading, spacing: 28) {
                    lockScreen
                    nearby
                    far
                    limits
                }
                .padding(.horizontal, 20)
            }
        }
        .onDisappear { wake.stopSearch() }
    }

    private var lockScreen: some View {
        VStack(alignment: .leading, spacing: 12) {
            Toggle(isOn: $isOn) {
                VStack(alignment: .leading) {
                    Text("Kilit ekranında canlı göster").type(.bodyStrong)
                    Text("Dynamic Island, StandBy ve Apple Watch'ta da görünür").type(.secondary).foregroundStyle(Palette.textMuted)
                }
            }
            .tint(Palette.accent)
            .card()
            .onChange(of: isOn) {
                LiveActivity.isOn = isOn
                Task { await model.present(canStart: true) }
            }
            if isOn, !LiveActivity.isAllowed {
                Notice { WarningText("iPhone Ayarları'nda Bakım Günlüğü için Canlı Etkinlikler kapalı. Açmadan kilit ekranında görünmez.") }
            }
            Text("Telefona bakan herkes değeri görebilir. Ana ekrana eklemek için boş bir yere basılı tutup \"Canlı şeker\" bileşenini seçin.")
                .type(.secondary).foregroundStyle(Palette.textMuted)
        }
    }

    private var nearby: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Sensör yanınızdaysa").sectionTitle()
            Text("Sensör bu telefonun yakınındaysa her ölçümde uygulamayı uyandırabilir. Değer yine seçtiğiniz kaynaktan gelir; sensöre komut gönderilmez.")
                .type(.secondary).foregroundStyle(Palette.textMuted)
            if let device = wake.device { chosen(device) } else { choices }
            if let problem = wake.problem { Notice { WarningText(problem) } }
        }
    }

    private func chosen(_ device: SensorWake.Device) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text("\(device.kind.title) · \(device.name)").type(.bodyStrong)
                Text(wake.lastContact.map { "Son uyandırma \(formatClock($0))" } ?? "Sensörün sinyali bekleniyor")
                    .type(.secondary).foregroundStyle(Palette.textMuted)
            }
            .card()
            Text("Sensörü değiştirince yeni sensörü burada yeniden seçin.").type(.secondary).foregroundStyle(Palette.textMuted)
            Button("Başka sensör seç") { wake.forget() }.buttonStyle(SecondaryButtonStyle())
        }
    }

    @ViewBuilder
    private var choices: some View {
        if wake.searching, wake.problem == nil {
            ProgressView("Sensör aranıyor. Beş dakikadan uzun sürebilir; bu ekranı açık tutun.").type(.secondary)
        }
        ForEach(wake.found) { device in
            Button("\(device.kind.title) · \(device.name)") { wake.choose(device) }.buttonStyle(SecondaryButtonStyle())
        }
        if !wake.searching { Button("Sensörü ara") { wake.search() }.buttonStyle(SecondaryButtonStyle()) }
    }

    @ViewBuilder
    private var far: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Sensör uzaktaysa").sectionTitle()
            Text("Kişisel günlüğün çalıştığı bilgisayar kaynağı okur ve her yeni ölçümü kilit ekranına yollar. Bunun için kaynağın giriş bilgisi o bilgisayara gönderilir ve orada şifreli saklanır; değer, Apple'ın bildirim hizmetinden geçer. Bilgisayarın açık ve internete bağlı kalması gerekir.")
                .type(.secondary).foregroundStyle(Palette.textMuted)
            if #unavailable(iOS 18) {
                Notice { Text("iOS 18 veya yenisi gerekir.") }
            } else if day.personal || remote.isOn {
                Toggle("Uzaktan güncelle", isOn: Binding { remote.isOn } set: { on in Task { await remote.turn(on, model, day) } })
                    .type(.bodyStrong).tint(Palette.accent).disabled(remote.busy).card()
            } else {
                Notice { Text("Önce Günlük sekmesinden kişisel günlüğe bağlanın.") }
            }
            if let problem = remote.problem { Notice { WarningText(problem) } }
        }
    }

    private var limits: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("iPhone'un sınırları").sectionTitle()
            Group {
                Text("Sensör uzaktaysa ve uzaktan güncelleme kapalıysa iPhone, uygulamayı ne zaman uyandıracağına kendi karar verir; değer gecikebilir. Ölçüm saati her zaman yazar, 15 dakikadan eski değer \"Güncel değil\" olur.")
                Text("iPhone canlı göstergeyi 8 saat sonra durdurur. Uygulamayı açınca süre baştan başlar. Kestirmeler uygulamasında \"Canlı şekeri yenile\" ile her gün belli saatlerde kendiliğinden yenilenmesini sağlayabilirsiniz.")
                Text("Uygulamayı uygulama değiştiriciden yukarı kaydırıp kapatırsanız güncelleme durur.")
            }
            .type(.secondary).foregroundStyle(Palette.textMuted)
        }
    }
}
