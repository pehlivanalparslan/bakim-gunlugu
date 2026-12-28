import BakimCore
import SwiftUI
import WidgetKit

/// Görünüm seçimi. Örnekler çizimdir; kişinin verisini göstermez.
struct DesignSetting: View {
    let plans: PlanModel
    @State private var failed = false
    /// Paketi olmayan kişinin dokunduğu tasarım.
    @State private var refused = false
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(tr("Tasarım")).sectionTitle()
            Text(tr("Yalnız görünüm değişir. Kayıtlarınız, hesaplar ve uyarılar üç tasarımda da aynıdır."))
                .type(.secondary).foregroundStyle(Palette.textMuted)
            let layout = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(spacing: 10)) : AnyLayout(HStackLayout(alignment: .top, spacing: 10))
            layout { ForEach(Design.allCases) { option($0) } }
            Text(Design.current.about).type(.body).fixedSize(horizontal: false, vertical: true).accessibilityHidden(true)
            if !plans.hasDesigns {
                if refused { LockedFeature(feature: .designs, plans: plans) }
                else if Design.current != .standard { muted(tr("Seçtiğiniz tasarım kalır. {0} tasarımına geçerseniz buna dönmek için paket gerekir.", Design.standard.name)) }
            }
            if failed { Notice { WarningText(tr("Ayar bu telefona kaydedilemedi. Yeniden deneyin.")) } }
        }
        .card()
    }

    private func option(_ design: Design) -> some View {
        let on = design == Design.current, locked = !on && design != .standard && !plans.hasDesigns
        return Button { choose(design) } label: {
            VStack(spacing: 8) {
                DesignPreview(design: design).frame(width: 90, height: 132)
                HStack(spacing: 4) {
                    if on { Image(systemName: "checkmark.circle.fill").font(.system(size: 14, weight: .semibold)).foregroundStyle(Palette.accent) }
                    if locked { Image(systemName: "lock").font(.system(size: 13, weight: .semibold)).foregroundStyle(Palette.textMuted) }
                    Text(design.name).type(.bodyStrong).lineLimit(1).minimumScaleFactor(0.7)
                }
            }
            .padding(6)
            .frame(maxWidth: .infinity)
            .overlay {
                RoundedRectangle(cornerRadius: 24, style: .continuous).strokeBorder(on ? Palette.accent : Palette.line, lineWidth: on ? 3 : 1)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("\(design.name). \(design.about)" + (locked ? " " + tr("Paket gerekir.") : ""))
        .accessibilityAddTraits(on ? [.isButton, .isSelected] : .isButton)
    }

    private func choose(_ design: Design) {
        guard design != Design.current else { return }
        // Seçili tasarım paket bitince değişmez; yalnız yeni seçim paket ister.
        refused = design != .standard && !plans.hasDesigns
        guard !refused else { return }
        failed = (try? AppDesign.save(design)) == nil
        if failed { return }
        Design.use(design)
        WidgetCenter.shared.reloadAllTimelines()
        Task { await LiveModel.shared.present(restart: true) }
    }
}
