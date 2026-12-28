import BakimCore
import SwiftUI

/// Bu telefona özgü ayarlar; giriş yapmadan da açılır.
struct SettingsSheet: View {
    let day: DayModel
    /// Oturum kapalıysa giriş formunun olduğu sekmeyi açar.
    let openDiary: () -> Void
    let close: () -> Void
    @Bindable private var ease = Ease.shared
    @State private var devices = false
    @State private var guide = false
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        Page {
            VStack(alignment: .leading, spacing: 20) {
                SheetHeader(title: tr("Ayarlar"), closeLabel: tr("Kapat"), close: close)
                VStack(alignment: .leading, spacing: 16) {
                    LinkCard(title: tr("Cihazlarım"), note: tr("Sensör, pompa ve günlük: durumu ve bağlantısı")) { devices = true }
                    LinkCard(title: tr("Kurulum rehberi"), note: tr("İlk açılıştaki adımları yeniden gösterir")) { guide = true }
                    DesignSetting(plans: day.plans)
                    LanguageSetting()
                    VStack(alignment: .leading, spacing: 16) {
                        Text(tr("Erişilebilirlik")).sectionTitle()
                        Text(tr("Yazı boyutu")).type(.bodyStrong)
                        LazyVGrid(columns: [GridItem(.adaptive(minimum: typeSize.isAccessibilitySize ? 240 : 130), spacing: 8)], spacing: 8) {
                            ForEach(EasePrefs.sizes, id: \.self) { size($0) }
                        }
                        turn(tr("Yüksek karşıtlık"), tr("Yazı ve çizgiler belirginleşir. Telefonunuzda bu ayar açıksa kendiliğinden uygulanır."), $ease.prefs.contrast)
                        turn(tr("Büyük düğmeler"), tr("Düğmeler ve alanlar büyür, daha kolay basılır."), $ease.prefs.big)
                        turn(tr("Yanıtları sesli oku"), Talk.shared.voice == nil ? tr("Bu cihazda uygun ses bulunamadı. Cihazın ayarlarından ses ekleyince çalışır.")
                            : tr("Sesli komutun yanıtı ve anlaşılan kayıt okunur. Yakınınızdakiler değerlerinizi duyabilir."), $ease.prefs.speak)
                    }
                    .card()
                    VStack(alignment: .leading, spacing: 6) {
                        Text(tr("Telefonun kendi ayarları")).sectionTitle()
                        Text(tr("VoiceOver, uyarıda yanıp sönen ışık, titreşim, renk filtreleri ve sesle denetim iPhone'un Ayarlar uygulamasında, Erişilebilirlik bölümündedir. Uygulama hepsiyle birlikte kullanılabilir."))
                            .type(.secondary).foregroundStyle(Palette.textMuted)
                    }
                    .card()
                }
                .padding(.horizontal, 20)
            }
        }
        .sheet(isPresented: $devices) { DevicesScreen(live: .shared, pump: .shared, day: day, openDiary: openDiary) }
        .fullScreenCover(isPresented: $guide) { SetupGuide(live: .shared, pump: .shared, day: day) { guide = false } }
    }

    private func size(_ percent: Int) -> some View {
        let on = ease.prefs.text == percent
        let title = switch percent {
        case 100: tr("Normal")
        case 125: tr("Büyük")
        case 150: tr("Daha büyük")
        default: tr("En büyük")
        }
        return Button { ease.prefs.text = percent } label: {
            Text(title)
                .type(TypeStyle(size: 15, weight: .semibold))
                .foregroundStyle(on ? Palette.background : Palette.text)
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .frame(maxWidth: .infinity)
                .tall(48)
                .background(on ? Palette.text : Palette.background, in: RoundedRectangle(cornerRadius: Corner.control, style: .continuous))
                .outlined(Corner.control)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(title)
        .accessibilityAddTraits(on ? .isSelected : [])
    }

    private func turn(_ title: String, _ about: String, _ on: Binding<Bool>) -> some View {
        Toggle(isOn: on) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title).type(.bodyStrong)
                Text(about).type(.secondary).foregroundStyle(Palette.textMuted)
            }
        }
        .tall(44)
    }
}
