import BakimCore
import SwiftUI
import WidgetKit

/// Dil seçimi. Dillerin adı çevrilmez; kişi kendi dilini her durumda tanır.
struct LanguageSetting: View {
    @State private var failed = false

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(Language.code == "en" ? tr("Dil") : "\(tr("Dil")) · Language").sectionTitle()
            Segments(label: tr("Dil"), options: Language.choices().map { ($0.code, $0.name) }, selection: Binding { Language.code } set: { choose($0) })
            if Language.code != "tr" { note(tr("Çeviriyi bir sağlık uzmanı kontrol etmedi. Emin olmadığınız yerde Türkçesine bakın.")) }
            if failed { Notice { WarningText(tr("Ayar bu telefona kaydedilemedi. Yeniden deneyin.")) } }
        }
        .card()
    }

    private func note(_ text: String) -> some View { Text(text).type(.secondary).foregroundStyle(Palette.textMuted) }

    private func choose(_ code: String) {
        guard code != Language.code else { return }
        failed = (try? AppLanguage.save(code)) == nil
        if failed { return }
        Language.use(code)
        // iOS'un kendi düğmeleri ve izin soruları uygulamanın bir sonraki açılışında bu dile geçer.
        UserDefaults.standard.set([code], forKey: "AppleLanguages")
        WidgetCenter.shared.reloadAllTimelines()
        WatchLink.shared.sync()
        Task { await LiveModel.shared.present(restart: true) }
    }
}
