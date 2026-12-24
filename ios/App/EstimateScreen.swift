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
                SheetHeader(title: "Kayıtlardan K/İ ve İDF", closeLabel: "Geri") { dismiss() }
                VStack(alignment: .leading, spacing: 18) {
                    if let done = model.done { Notice { Text(done) } }
                    if let estimate = model.estimate {
                        if let blocked = estimate.blocked { Notice { WarningText(blocked) } } else { results(estimate) }
                        if let previous = estimate.previous, model.editable { restore(previous) }
                    } else if model.busy {
                        ProgressView("Hesaplanıyor…").frame(maxWidth: .infinity).padding(.top, 60)
                    }
                }
                .padding(.horizontal, 20)
            }
        }
        .safeAreaInset(edge: .bottom, spacing: 0) { submit }
        .task { await model.load() }
        .onChange(of: model.done) { if let done = model.done { AccessibilityNotification.Announcement(done).post() } }
    }

    @ViewBuilder
    private var submit: some View {
        let count = model.selected.count
        if model.estimate == nil, !model.busy {
            SubmitBar(title: "Yeniden dene", message: model.error, enabled: true) { Task { await model.load() } }
        } else if model.editable, !model.offers.isEmpty {
            SubmitBar(title: count == 0 ? "Uygulamak istediklerinizi seçin" : "Seçilenleri uygula (\(count))", message: model.error,
                      enabled: count > 0 && !model.busy) { Task { await model.apply() } }
        } else if model.editable, let draft = model.estimate?.draft {
            SubmitBar(title: "Bu değerlerle doz ayarlarımı doldur", message: model.error, enabled: !model.busy) {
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
        Text("Son \(estimate.days) günde yazdığınız öğün, doz ve sensör değerlerinden hesaplandı. Uygulayıp uygulamamak size kalmış.").type(.body)
        ForEach(estimate.rows.filter { !$0.isEmpty }) { card($0) }
        if !empty.isEmpty {
            VStack(alignment: .leading, spacing: 10) {
                Text("Henüz hesaplanamayanlar").sectionTitle()
                ForEach(empty) { Text("\($0.title): \($0.text)").type(.body) }
            }
            .card()
        }
        if !model.offers.isEmpty, !model.editable { muted("Bu ayarları değiştirme izniniz yok.") }
        if !estimate.skipped.isEmpty {
            DisclosureGroup("Kullanılmayan kayıtlar (\(estimate.skipped.reduce(0) { $0 + $1.count }))") {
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
            if let current = row.current { Text("Ayarınız: \(row.amount(current))").type(.bodyStrong) }
            if let value = row.value { Text("Kayıtlardan çıkan: \(row.amount(value))").type(.bodyStrong) }
            Text(row.text).type(.body)
            if let offer = row.offer, let current = row.current {
                if model.editable {
                    Toggle("\(formatNumber(current)) yerine \(row.amount(offer)) kullan",
                           isOn: Binding { model.chosen.contains(row.id) } set: { _ in model.toggle(row.id) })
                        .type(.bodyStrong)
                        .disabled(model.busy)
                } else {
                    Text("Önerilen: \(row.amount(offer))").type(.bodyStrong)
                }
            }
            if !row.records.isEmpty {
                DisclosureGroup("Dayandığı kayıtlar (\(row.records.count))") { lines(row.records.map(row.line)) }.type(.bodyStrong)
            }
        }
        .card()
    }

    private func restore(_ previous: DoseEstimate.Previous) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("Önceki değerler").sectionTitle()
            muted("\(formatDateTime(previous.at)) tarihine kadar")
            ForEach(previous.periods, id: \.from) {
                Text("\($0.from): K/İ \(formatNumber($0.gramsPerUnit)) g, İDF \(formatNumber($0.mgDlPerUnit)) mg/dL").type(.body)
            }
            Button("Önceki değerlere dön") { Task { await model.restore() } }.buttonStyle(SecondaryButtonStyle()).disabled(model.busy)
        }
        .card()
    }

    private func lines(_ texts: [String]) -> some View {
        VStack(alignment: .leading, spacing: 6) { ForEach(texts, id: \.self) { muted("• \($0)") } }
            .frame(maxWidth: .infinity, alignment: .leading)
    }
}
