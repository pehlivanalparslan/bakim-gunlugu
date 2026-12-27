import BakimCore
import SwiftUI

/// K/İ ve İDF'nin kayıtlardan tahmini. Kişi seçip uygulamadıkça hiçbir ayar değişmez.
struct EstimateScreen: View {
    let onDraft: ([DoseEstimate.Draft]) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var model: EstimateModel

    init(now: NowModel, onDraft: @escaping ([DoseEstimate.Draft]) -> Void) {
        self.onDraft = onDraft
        _model = State(initialValue: EstimateModel(day: now.day) { now.use($0) })
    }

    var body: some View {
        Page {
            VStack(alignment: .leading, spacing: 18) {
                SheetHeader(title: tr("Kayıtlardan K/İ ve İDF"), closeLabel: tr("Geri")) { dismiss() }
                VStack(alignment: .leading, spacing: 18) {
                    if let done = model.done { Notice { Text(done) } }
                    if let estimate = model.estimate {
                        if let blocked = estimate.blocked { Notice { WarningText(blocked) } } else { results(estimate) }
                        if let previous = estimate.previous, model.editable { restore(previous) }
                    } else if model.busy {
                        ProgressView(tr("Hesaplanıyor…")).frame(maxWidth: .infinity).padding(.top, 60)
                    }
                }
                .padding(.horizontal, 20)
            }
        }
        .safeAreaInset(edge: .bottom, spacing: 0) { submit }
        .task { await model.load() }
        .task { await model.ai.load() }
        .onDisappear { model.ai.stop() }
        .onChange(of: model.done) { if let done = model.done { AccessibilityNotification.Announcement(done).post() } }
    }

    @ViewBuilder
    private var submit: some View {
        let count = model.selected.count
        if model.estimate == nil, !model.busy {
            SubmitBar(title: tr("Yeniden dene"), message: model.error, enabled: true) { Task { await model.load() } }
        } else if model.editable, !model.offers.isEmpty {
            SubmitBar(title: count == 0 ? tr("Uygulamak istediklerinizi seçin") : tr("Seçilenleri uygula ({0})", count), message: model.error,
                      enabled: count > 0 && !model.busy) { Task { await model.apply() } }
        } else if model.editable, let draft = model.estimate?.draft {
            SubmitBar(title: tr("Bu değerlerle doz ayarlarımı doldur"), message: model.error, enabled: !model.busy) {
                onDraft(draft)
                dismiss()
            }
        } else if let error = model.error {
            Notice { WarningText(error) }.padding(20)
        }
    }

    @ViewBuilder
    private func results(_ estimate: DoseEstimate) -> some View {
        let empty = estimate.rows.filter(\.isEmpty)
        Text(tr("Son {0} günde yazdığınız öğün, doz ve sensör değerlerinden hesaplandı. Uygulayıp uygulamamak size kalmış.", estimate.days)).type(.body)
        ForEach(estimate.rows.filter { !$0.isEmpty }) { card($0) }
        if !empty.isEmpty {
            VStack(alignment: .leading, spacing: 10) {
                Text(tr("Henüz hesaplanamayanlar")).sectionTitle()
                ForEach(empty) { Text("\($0.title): \($0.text)").type(.body) }
            }
            .card()
        }
        AiPanel(model: model.ai)
        if !model.offers.isEmpty, !model.editable { muted(tr("Bu ayarları değiştirme izniniz yok.")) }
        if !estimate.skipped.isEmpty {
            DisclosureGroup(tr("Kullanılmayan kayıtlar ({0})", estimate.skipped.reduce(0) { $0 + $1.count })) {
                lines(estimate.skipped.map { "\($0.text): \($0.count)" })
            }
            .type(.bodyStrong)
            .card()
        }
        lines(estimate.notes)
    }

    private func card(_ row: DoseEstimate.Row) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(row.title).sectionTitle()
            if let current = row.current { Text(tr("Ayarınız: {0}", row.amount(current))).type(.bodyStrong) }
            if let value = row.value { Text(tr("Kayıtlardan çıkan: {0}", row.amount(value))).type(.bodyStrong) }
            Text(row.text).type(.body)
            if let offer = row.offer, let current = row.current {
                if model.editable {
                    choice(tr("{0} yerine {1} kullan", formatNumber(current), row.amount(offer)), row, .app)
                } else {
                    Text(tr("Önerilen: {0}", row.amount(offer))).type(.bodyStrong)
                }
                if let proposal = model.proposal(row) {
                    let title = proposal.to == offer ? tr("Yapay zeka da bu değeri öneriyor:") : tr("Yapay zekanın önerisi {0}:", row.amount(proposal.to))
                    Text("\(title) \(proposal.reason)").type(.body)
                    if proposal.to != offer, model.editable {
                        choice(tr("{0} yerine {1} kullan (yapay zeka)", formatNumber(current), row.amount(proposal.to)), row, .ai)
                    }
                }
            }
            if !row.records.isEmpty {
                DisclosureGroup(tr("Dayandığı kayıtlar ({0})", row.records.count)) { lines(row.records.map(row.line)) }.type(.bodyStrong)
            }
        }
        .card()
    }

    private func choice(_ title: String, _ row: DoseEstimate.Row, _ source: EstimateModel.Source) -> some View {
        Toggle(title, isOn: Binding { model.chosen[row.id] == source } set: { _ in model.toggle(row.id, source) })
            .type(.bodyStrong)
            .disabled(model.busy)
    }

    private func restore(_ previous: DoseEstimate.Previous) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(tr("Önceki değerler")).sectionTitle()
            muted(tr("{0} tarihine kadar", formatDateTime(previous.at)))
            ForEach(previous.periods, id: \.from) {
                Text(tr("{0}: K/İ {1} g, İDF {2} mg/dL", $0.from, formatNumber($0.gramsPerUnit), formatNumber($0.mgDlPerUnit))).type(.body)
            }
            Button(tr("Önceki değerlere dön")) { Task { await model.restore() } }.buttonStyle(SecondaryButtonStyle()).disabled(model.busy)
        }
        .card()
    }

    private func lines(_ texts: [String]) -> some View {
        VStack(alignment: .leading, spacing: 6) { ForEach(texts, id: \.self) { muted("• \($0)") } }
            .frame(maxWidth: .infinity, alignment: .leading)
    }
}
