import BakimCore
import SwiftUI

/// Kaydın bütün alanları. Olası kopyada önce iki doz yan yana gösterilir ve karar istenir.
struct DetailSheet: View {
    let item: Item
    let view: DayView?
    /// Kişi kayıt değiştirebiliyorsa düzeltme ve kopya kararı gösterilir.
    let write: Bool
    let setSeparate: (String, SeparateChoice) async -> Bool
    let edit: (CareEvent) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var saving = false
    @State private var failed = false

    private var events: [CareEvent] { view?.events ?? [] }

    var body: some View {
        Page {
            VStack(alignment: .leading, spacing: 20) {
                SheetHeader(title: item.events.contains { $0.possibleDuplicateOf != nil } ? tr("Olası kopya") : item.row.title,
                            closeLabel: tr("Kapat")) { dismiss() }
                VStack(alignment: .leading, spacing: 20) {
                    ForEach(item.events) { event in
                        if write, let choice = separateChoice(event, in: events) { decision(event, choice) }
                        fields(event)
                        if write, event.editable == true {
                            Button(tr("Düzelt veya sil")) { edit(event) }.buttonStyle(SecondaryButtonStyle())
                        }
                    }
                }
                .padding(.horizontal, 20)
            }
        }
    }

    private func fields(_ event: CareEvent) -> some View {
        VStack(spacing: 0) {
            ForEach(Array(detailFields(event).enumerated()), id: \.offset) { _, field in
                VStack(alignment: .leading, spacing: 1) {
                    Text(field.label).type(.secondary).foregroundStyle(Palette.textMuted)
                    Text(field.value).type(.body)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.vertical, 10)
                .padding(.horizontal, 16)
                .rowLine()
                .accessibilityElement(children: .combine)
            }
        }
        .rowCard()
    }

    private func decision(_ event: CareEvent, _ choice: SeparateChoice) -> some View {
        VStack(alignment: .leading, spacing: 20) {
            if let pair = DosePair(event, in: events) {
                Text(choice.separate ? tr("Bu iki kayıt aynı doz mu, yoksa ikisi de verildi mi?") : tr("Bu iki kayıt ayrı doz olarak onaylandı."))
                    .type(.question).accessibilityAddTraits(.isHeader)
                VStack(alignment: .leading, spacing: 8) {
                    dose(pair.first)
                    Text(pair.distance).type(.secondary).foregroundStyle(Palette.textMuted).padding(.horizontal, 16)
                    dose(pair.second)
                }
                totals(event, choice)
            }
            Text(choice.text).type(TypeStyle(size: 15)).foregroundStyle(Palette.textMuted)
            VStack(spacing: 12) {
                if failed {
                    Notice {
                        WarningText(tr("İşlem tamamlanamadı. Kapatıp günü yenileyin ve kaydın durumunu kontrol edin."))
                    }
                }
                Button(choice.button) {
                    saving = true
                    failed = false
                    Task {
                        if await setSeparate(event.id, choice) { dismiss() } else { failed = true }
                        saving = false
                    }
                }
                .buttonStyle(PrimaryButtonStyle())
                .disabled(saving)
                Button(choice.separate ? tr("Şimdilik böyle kalsın") : tr("Günlüğe dön")) { dismiss() }
                    .buttonStyle(SecondaryButtonStyle())
            }
            Text(tr("Kayıt ayrıntıları")).sectionTitle()
        }
    }

    private func dose(_ event: CareEvent) -> some View {
        let state = event.countedUnits == nil ? tr("Toplama katılmadı")
            : event.separateFrom != nil ? tr("Ayrı doz olarak onaylandı") : tr("Toplama katıldı")
        let row = shortRow(event)
        return RecordRow(kind: .insulin, title: "\(formatTime(event.effectiveAt)) · \(row.title)",
                         notes: [event.source.name, state], value: row.value)
            .rowCard()
            .accessibilityElement(children: .combine)
    }

    /// Onaydan sonraki toplam yalnız önizlemedir; asıl toplamı arka uç hesaplar ve gün yeniden yüklenir.
    @ViewBuilder
    private func totals(_ event: CareEvent, _ choice: SeparateChoice) -> some View {
        if let total = view?.summary.total {
            HStack(alignment: .top, spacing: 16) {
                figure(tr("Şu anki toplam"), total, Palette.text)
                if choice.separate, let units = event.deliveredUnits {
                    figure(tr("Onaylarsanız"), total + units, Palette.insulin)
                }
            }
            .padding(.top, 20)
            .rowLine()
        }
    }

    private func figure(_ label: String, _ units: Double, _ color: Color) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(label).type(.secondary).foregroundStyle(Palette.textMuted)
            Text(formatNumber(units)).type(TypeStyle(size: 32, weight: .semibold, maxScale: 1.5)).foregroundStyle(color)
            Text(tr("ünite")).type(.secondary).foregroundStyle(Palette.textMuted)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("\(label): \(formatUnits(units))")
    }
}
