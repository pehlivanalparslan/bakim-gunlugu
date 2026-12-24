import BakimCore
import SwiftUI

/// Canlı ekrandaki özet: son bolus, süren geçici bazal ve bütün kayıtlara geçiş.
struct InsulinSummary: View {
    let model: LiveModel
    let vendor: Vendor
    let now: Date

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(tr("İnsülin")).sectionTitle()
            if let error = model.insulinError { Notice { WarningText(errorText(error)) } }
            if let log = model.insulin {
                VStack(spacing: 0) {
                    if let last = log.boluses.first {
                        BolusRow(bolus: last, label: tr("Son bolus"))
                    } else {
                        note(tr("Son 24 saatte bolus kaydı yok. Kaynağa yazılmamış bir doz burada görünmez."))
                    }
                    if let basal = log.currentBasal(now: now) {
                        BasalRow(basal: basal, label: tr("Süren bazal"))
                    } else {
                        note(tr("Süren geçici bazal kaydı yok. Programlı bazal burada görünmez."))
                    }
                    NavigationLink { InsulinHistory(log: log) } label: {
                        HStack {
                            Text(tr("Son 24 saatin insülin kayıtları")).type(.bodyStrong).foregroundStyle(Palette.accent)
                                .multilineTextAlignment(.leading)
                            Spacer(minLength: 12)
                            Image(systemName: "chevron.right").font(.system(size: 14, weight: .semibold))
                                .foregroundStyle(Palette.textMuted).accessibilityHidden(true)
                        }
                        .padding(.horizontal, 16)
                        .frame(minHeight: 56)
                        .contentShape(Rectangle())
                        .rowLine()
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(tr("Son 24 saatin insülin kayıtları"))
                }
                .rowCard()
                if let readAt = model.insulinReadAt {
                    Text(tr("{0} {1} saatinde okundu", vendor.title, formatClock(readAt))).type(.secondary).foregroundStyle(Palette.textMuted)
                }
            } else if model.insulinError == nil {
                ProgressView(tr("Yükleniyor…"))
            }
        }
    }

    private func note(_ text: String) -> some View {
        Text(text).type(.secondary).foregroundStyle(Palette.textMuted)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(16)
            .rowLine()
    }

    private func errorText(_ error: SourceError) -> String {
        error == .badLogin
            ? tr("{0} insülin kayıtlarını okuma izni vermedi. Erişim anahtarının yetkisini kontrol edin.", vendor.title)
            : tr("İnsülin kayıtları okunamadı. {0}", error.text(vendor))
    }
}

private struct InsulinHistory: View {
    let log: InsulinLog

    var body: some View {
        Page {
            VStack(alignment: .leading, spacing: 20) {
                Text(tr("Kayıtlar kaynaktaki gibi gösterilir; toplam hesaplanmaz. Süren veya yarıda kesilen bolusun miktarı sonradan düzelebilir. Aynı dozu iki uygulama yazdıysa iki kez görünür."))
                    .type(.secondary).foregroundStyle(Palette.textMuted).padding(.horizontal, 8)
                if log.incomplete { Notice { WarningText(tr("Bazı kayıtlar alınamadı. Liste eksik.")) } }
                section(tr("Boluslar"), isEmpty: log.boluses.isEmpty) {
                    ForEach(log.boluses) { BolusRow(bolus: $0, label: $0.title) }
                }
                section(tr("Geçici bazallar"), isEmpty: log.basals.isEmpty) {
                    ForEach(log.basals) { BasalRow(basal: $0, label: tr("Geçici bazal")) }
                }
                Text(tr("Hız, verilen miktar değildir. Programlı bazal burada görünmez."))
                    .type(.secondary).foregroundStyle(Palette.textMuted).padding(.horizontal, 8)
            }
            .padding(.horizontal, 12)
            .padding(.top, 12)
        }
        .toolbar(.visible, for: .navigationBar)
        .navigationTitle(tr("İnsülin kayıtları"))
        .navigationBarTitleDisplayMode(.inline)
    }

    private func section(_ title: String, isEmpty: Bool, @ViewBuilder rows: () -> some View) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(title).sectionTitle().padding(.horizontal, 8)
            if isEmpty { Text(tr("Kayıt yok")).type(.body).card() } else { VStack(spacing: 0) { rows() }.rowCard() }
        }
    }
}

private struct BolusRow: View {
    let bolus: Bolus
    let label: String

    var body: some View {
        RecordRow(kind: .insulin, title: bolus.amountText,
                  notes: ["\(formatClock(bolus.time)) · \(label)"] + [bolus.enteredBy].compactMap { $0 })
            .accessibilityElement(children: .combine)
    }
}

private struct BasalRow: View {
    let basal: Basal
    let label: String

    var body: some View {
        RecordRow(kind: .insulin, title: basal.rateText,
                  notes: ["\(formatClock(basal.start))–\(basal.end.map { formatClock($0) } ?? tr("sürüyor")) · \(label)"])
            .accessibilityElement(children: .combine)
    }
}
