import BakimCore
import SwiftUI

/// İlk açılışta ve Ayarlar'dan açılan kurulum rehberi. Her adım geçilebilir; bağlı olanlar bağlı görünür.
struct SetupGuide: View {
    let live: LiveModel
    let pump: PumpModel
    let day: DayModel
    let close: () -> Void
    @State private var step = GuideStep.welcome
    @State private var source = false
    @State private var sensorDevice: String?
    private let alerts = GlucoseAlerts.shared

    var body: some View {
        TimelineView(.periodic(from: .now, by: 30)) { context in
            Page {
                VStack(alignment: .leading, spacing: 18) {
                    header
                    content(now: context.date)
                }
                .padding(.horizontal, 20)
                .padding(.top, 20)
            }
            // Yeni adım baştan görünür.
            .id(step)
        }
        .safeAreaInset(edge: .bottom, spacing: 0) { buttons }
        .background(Palette.background)
        .sheet(isPresented: $source) { SourceSignIn(model: live) }
        .background { Color.clear.connectsDiary(day, in: .setup) }
    }

    @ViewBuilder
    private var header: some View {
        if let number = step.number, let previous = step.previous {
            HStack(spacing: 12) {
                SquareButton(symbol: "chevron.left", label: tr("Geri")) { step = previous }
                Text(tr("Adım {0} / {1}", number, GuideStep.count)).type(.secondary).foregroundStyle(Palette.textMuted)
                Spacer(minLength: 0)
            }
        }
    }

    private func title(_ text: String) -> some View { Text(text).type(.title).accessibilityAddTraits(.isHeader) }

    @ViewBuilder
    private func content(now: Date) -> some View {
        switch step {
        case .welcome:
            title(tr("Bakım Günlüğü'ne hoş geldiniz"))
            Text(tr("Tip 1 diyabette şekeri izlemeyi ve kayıt tutmayı kolaylaştırır. Kurulumda her adımı geçebilir, sonra Ayarlar'dan dönebilirsiniz.")).type(.body)
            VStack(alignment: .leading, spacing: 16) {
                feature("waveform.path.ecg", tr("Canlı şeker"), tr("Sensörünüzün değeri uygulamada ve kilit ekranında görünür."))
                feature("list.bullet.rectangle.portrait", tr("Günlük ve raporlar"), tr("Öğün, insülin ve ölçüm kayıtları; hedef aralıkta geçen süre."))
                feature("cross.case", tr("Bakım"), tr("Set ve sensör değişimi, malzeme, hatırlatmalar ve acil durum kartı."))
            }
            .card()
            Text(tr("Uygulama sensörünüzün alarmının yerine geçmez ve pompaya komut göndermez.")).type(.secondary).foregroundStyle(Palette.textMuted)
        case .design:
            title(tr("Görünümü seçin"))
            Text(tr("Seçtiğiniz görünüm hemen uygulanır; Ayarlar'dan her zaman değiştirebilirsiniz.")).type(.body)
            DesignSetting(plans: day.plans)
        case .sensor:
            title(tr("Sensörünüzü bağlayın"))
            Text(tr("Şeker, sensörünüzün markasına ait hesaptan okunur. Markayı seçince hangi hesabın gerektiği yazar; kullanıcı adını ve şifresini hazırlayın. Sensörün kendi uygulamasını silmeyin.")).type(.body)
            SetupState(title: live.login.map { "\(tr("Sensör")): \($0.vendor.title)" } ?? tr("Sensör"), line: live.line(now: now)).card()
            if !live.signedIn {
                Text(tr("Dexcom kullanıyorsanız önce Dexcom uygulamasında Paylaşım'ı açıp en az bir takipçi ekleyin; yoksa değer gelmez.")).type(.secondary).foregroundStyle(Palette.textMuted)
                DeviceHelp(kinds: [.sensor], connection: live, connected: nil, chosen: $sensorDevice).card()
            }
        case .pump:
            title(tr("Pompa, Loop veya kalem"))
            Text(tr("Dozlarınızın kayda nasıl geçeceğini seçin.")).type(.body)
            Text(tr("Emin değilseniz bu adımı geçin; dozları elle de yazabilirsiniz.")).type(.secondary).foregroundStyle(Palette.textMuted)
            if doses(live, pump) != nil || Setup.shared.usesPen { SetupState(title: tr("Pompa, Loop veya kalem"), line: pumpLine(live, pump, now: now)).card() }
            PumpHelp(live: live, pump: pump).card()
        case .phone:
            title(tr("Kilit ekranı ve bildirimler"))
            if !live.signedIn { Notice { Text(tr("Sensör bağlı değil. Buradaki seçimler sensörü bağlayınca çalışır.")) } }
            PhoneSetup(live: live)
        case .diary:
            title(tr("Günlüğünüzü bağlayın"))
            Text(tr("Öğün, insülin ve ölçüm kayıtları, raporlar ve bakım hatırlatmaları günlükte durur. Günlük bu telefonda değil, bir sunucudadır. Bağlanmak için davet bağlantısı veya sunucunun adresi gerekir; ikisi de yoksa sonraki ekran kimden isteyeceğinizi yazar.")).type(.body)
            SetupState(title: tr("Günlük"), line: day.line).card()
            Text(tr("Canlı şeker, kilit ekranı ve şeker uyarısı günlük olmadan da çalışır.")).type(.secondary).foregroundStyle(Palette.textMuted)
        case .done:
            title(live.signedIn ? tr("Kurulum tamam") : tr("Şimdilik bu kadar"))
            VStack(alignment: .leading, spacing: 16) {
                SetupState(title: tr("Sensör"), line: live.line(now: now))
                SetupState(title: tr("Pompa, Loop veya kalem"), line: pumpLine(live, pump, now: now))
                SetupState(title: tr("Şeker uyarısı"), line: alertLine(on: alerts.on, allowed: alerts.phone.allowed, sensor: live.signedIn))
                SetupState(title: tr("Günlük"), line: day.line)
            }
            .card()
            Text(tr("Eksikleri istediğiniz zaman Ayarlar'daki Cihazlarım'dan tamamlayabilirsiniz.")).type(.body)
        }
    }

    private func feature(_ symbol: String, _ name: String, _ about: String) -> some View {
        HStack(alignment: .top, spacing: 14) {
            Image(systemName: symbol).font(.system(size: 20, weight: .semibold)).foregroundStyle(Palette.accent).frame(width: 28).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                Text(name).type(.bodyStrong)
                Text(about).type(.secondary).foregroundStyle(Palette.textMuted)
            }
        }
        .accessibilityElement(children: .combine)
    }

    private var buttons: some View {
        VStack(spacing: 8) {
            switch step {
            case .welcome:
                Button(tr("Kuruluma başla")) { step = .design }.buttonStyle(PrimaryButtonStyle())
                Button(tr("Kurulumu geç"), action: close).buttonStyle(SecondaryButtonStyle())
            case .sensor where !live.signedIn:
                Button(tr("Sensörü bağla")) { source = true }.buttonStyle(PrimaryButtonStyle())
                skip
            case .diary where !day.personal:
                Button(tr("Kişisel günlüğe bağlan")) { day.openConnect(in: .setup) }.buttonStyle(PrimaryButtonStyle())
                Button(tr("Günlüksüz devam et")) {
                    Setup.shared.skipDiary(true)
                    step = .done
                }
                .buttonStyle(SecondaryButtonStyle())
            case .design, .sensor, .pump, .phone, .diary:
                Button(tr("Devam")) { step = step.next }.buttonStyle(PrimaryButtonStyle())
            case .done:
                Button(tr("Uygulamayı aç"), action: close).buttonStyle(PrimaryButtonStyle())
            }
        }
        .frame(maxWidth: 640)
        .padding(.horizontal, 20)
        .padding(.vertical, 12)
        .frame(maxWidth: .infinity)
        .background(Palette.background)
        .rowLine()
    }

    private var skip: some View { Button(tr("Bu adımı geç")) { step = step.next }.buttonStyle(SecondaryButtonStyle()) }
}
