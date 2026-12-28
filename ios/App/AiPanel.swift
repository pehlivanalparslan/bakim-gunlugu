import BakimCore
import SwiftUI

/// İsteğe bağlı yapay zeka yorumu. Bağlı değilse veya kişi açamıyorsa yer kaplamaz.
struct AiPanel: View {
    let model: AiModel
    var quiet = false
    @State private var open = false

    var body: some View {
        if model.visible(quiet: quiet), let view = model.view {
            VStack(alignment: .leading, spacing: 10) {
                Text(tr("Yapay zeka yorumu")).sectionTitle()
                if model.locked { LockedFeature(feature: .ai, plans: model.plans) } else if view.on { comment }
                if let error = model.error { Notice { WarningText(error) } }
                if model.waits { Button(tr("Yorum iste")) { model.ask(again: false) }.buttonStyle(SecondaryButtonStyle()) }
                if model.mayAskAgain { Button(tr("Yeniden yorumla")) { model.ask(again: true) }.buttonStyle(SecondaryButtonStyle()) }
                if view.on, let quota = model.quota {
                    muted(commentsLeft(quota))
                    if quota.left == 0, model.plans.here?.plan != "family" { PlansButton(plans: model.plans) }
                }
                if view.mayChange, !model.locked || view.on {
                    DisclosureGroup(view.on ? tr("Ne gönderiliyor, nasıl kapatılır?") : tr("Yapay zeka yorumu ekle (isteğe bağlı)"), isExpanded: $open) {
                        VStack(alignment: .leading, spacing: 10) {
                            ForEach(view.consent, id: \.self) { Text("• \($0)").type(.body) }
                            Button(view.on ? tr("Yapay zekayı kapat") : tr("Kabul ediyorum, aç")) {
                                Task {
                                    await model.turn(on: !view.on)
                                    if model.error == nil { open = false }
                                }
                            }
                            .buttonStyle(SecondaryButtonStyle())
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.top, 8)
                    }
                    .type(.bodyStrong)
                }
            }
            .card()
            .onChange(of: model.answer) {
                guard let answer = model.answer, let text = answer.written ? answer.summary : answer.note else { return }
                AccessibilityNotification.Announcement(text).post()
            }
        }
    }

    @ViewBuilder
    private var comment: some View {
        if model.busy { Text(tr("Yapay zeka yorumluyor… Ekrandaki sonuç bunu beklemez.")).type(.body) }
        if model.stale { Text(tr("Ölçüm veya kayıtlar değiştiği için önceki yorum kaldırıldı.")).type(.body) }
        if let answer = model.answer {
            if answer.written {
                if answer.test { Notice { WarningText(tr("Test verisi: bu yorum uydurmadır, kayıtlarınıza bakılmadı.")) } }
                Text(answer.summary ?? "").type(.body)
                ForEach(answer.points, id: \.self) { Text("• \($0)").type(.body) }
                muted(tr("Bunu yapay zeka yazdı ve yanılabilir. Bu bölümün dışındaki sonuçlar uygulamanın kendi hesabıdır."))
            } else if let note = answer.note {
                Text(note).type(.body)
            }
        }
    }
}
