import BakimCore
import SwiftUI

/// 1 ünitenin şekeri ne kadar düşürdüğü. Hiçbir ayarı değiştirmez.
struct SensitivityReport: View {
    let sensitivity: Sensitivity
    let personal: Bool

    var body: some View {
        muted(tr("{0} – {1}, {2} uygun düzeltme.", formatDayMonth(sensitivity.from), formatDayMonth(sensitivity.to), sensitivity.records) + (personal ? "" : tr(" Örnek veri.")))
            .padding(.horizontal, 8)
        if let blocked = sensitivity.blocked {
            Notice { WarningText(blocked) }
        } else {
            groups(tr("Günün saatlerine göre"), tr("1 ünite insülinin 4 saatte düşürdüğü şeker. Büyük değer, daha yüksek duyarlılık demektir."), sensitivity.hours).card()
            groups(tr("Zaman içinde"), nil, sensitivity.periods).card()
            ForEach(sensitivity.links, id: \.title) { groups($0.title, $0.text, $0.groups).card() }
            reading.card()
        }
    }

    private var reading: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(tr("Bu sonuç nasıl okunur?")).sectionTitle()
            ForEach(sensitivity.notes, id: \.self) { muted("• \($0)") }
            if !sensitivity.skipped.isEmpty {
                DisclosureGroup(tr("Kullanılmayan kayıtlar ({0})", sensitivity.skipped.reduce(0) { $0 + $1.count })) {
                    VStack(alignment: .leading, spacing: 6) { ForEach(sensitivity.skipped, id: \.text) { muted("• \($0.text): \($0.count)") } }
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                .type(.bodyStrong)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func groups(_ title: String, _ note: String?, _ groups: [Sensitivity.Group]) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            Text(title).sectionTitle()
            if let note { Text(note).type(.body) }
            ForEach(groups, id: \.title) { group in
                VStack(alignment: .leading, spacing: 4) {
                    ViewThatFits(in: .horizontal) {
                        HStack { heading(group) }
                        VStack(alignment: .leading, spacing: 2) { heading(group) }
                    }
                    if let range = group.range { SensitivityBar(range: range, current: group.currentMgDl, scale: sensitivity.scale) }
                    muted(group.text)
                }
                .accessibilityElement(children: .combine)
            }
            if groups.contains(where: { $0.range != nil && $0.currentMgDl != nil }) { muted(tr("Dikey çizgi, girdiğiniz İDF.")) }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    @ViewBuilder
    private func heading(_ group: Sensitivity.Group) -> some View {
        Text(group.title).type(.bodyStrong)
        if let text = group.rangeText {
            Spacer(minLength: 0)
            Text(text).type(.bodyStrong)
        }
    }
}

private struct SensitivityBar: View {
    let range: ClosedRange<Double>
    let current: Double?
    let scale: Double

    var body: some View {
        GeometryReader { space in
            let point = space.size.width / scale
            ZStack(alignment: .leading) {
                Capsule().fill(Palette.segmentTrack).frame(height: 10)
                RoundedRectangle(cornerRadius: 4).fill(Palette.insulin)
                    .frame(width: max(4, (range.upperBound - range.lowerBound) * point), height: 10)
                    .offset(x: range.lowerBound * point)
                if let current { Rectangle().fill(Palette.text).frame(width: 2).offset(x: current * point - 1) }
            }
            .frame(maxHeight: .infinity)
        }
        .frame(height: 18)
        .accessibilityHidden(true)
    }
}
