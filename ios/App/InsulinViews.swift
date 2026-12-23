import BakimCore
import SwiftUI

/// Canlı ekrandaki özet: son bolus, süren geçici bazal ve bütün kayıtlara geçiş.
struct InsulinSummary: View {
    let model: LiveModel
    let vendor: Vendor
    let now: Date

    var body: some View {
        if let error = model.insulinError {
            Label(errorText(error), systemImage: "exclamationmark.triangle")
        }
        if let log = model.insulin {
            if let last = log.boluses.first {
                BolusRow(bolus: last, label: "Son bolus")
            } else {
                Text("Son 24 saatte bolus kaydı yok. Kaynağa yazılmamış bir doz burada görünmez.")
            }
            if let basal = log.currentBasal(now: now) {
                BasalRow(basal: basal, label: "Süren bazal")
            } else {
                Text("Süren geçici bazal kaydı yok. Programlı bazal burada görünmez.").foregroundStyle(.secondary)
            }
            NavigationLink("Son 24 saatin insülin kayıtları") { InsulinHistory(log: log) }
            if let readAt = model.insulinReadAt {
                Text("\(vendor.title) \(formatClock(readAt)) saatinde okundu").font(.footnote).foregroundStyle(.secondary)
            }
        } else if model.insulinError == nil {
            ProgressView("Yükleniyor…")
        }
    }

    private func errorText(_ error: SourceError) -> String {
        error == .badLogin
            ? "\(vendor.title) insülin kayıtlarını okuma izni vermedi. Erişim anahtarının yetkisini kontrol edin."
            : "İnsülin kayıtları okunamadı. \(error.text(vendor))"
    }
}

private struct InsulinHistory: View {
    let log: InsulinLog

    var body: some View {
        List {
            Section {
                Text("Kayıtlar kaynaktaki gibi gösterilir; toplam hesaplanmaz. Süren veya yarıda kesilen bolusun miktarı sonradan düzelebilir. Aynı dozu iki uygulama yazdıysa iki kez görünür.")
                    .font(.footnote)
                if log.incomplete {
                    Label("Bazı kayıtlar alınamadı. Liste eksik.", systemImage: "exclamationmark.triangle")
                }
            }
            Section {
                if log.boluses.isEmpty { Text("Kayıt yok") }
                ForEach(log.boluses) { BolusRow(bolus: $0, label: $0.title) }
            } header: { Text("Boluslar").textCase(nil) }
            Section {
                if log.basals.isEmpty { Text("Kayıt yok") }
                ForEach(log.basals) { BasalRow(basal: $0, label: "Geçici bazal") }
            } header: { Text("Geçici bazallar").textCase(nil) } footer: {
                Text("Hız, verilen miktar değildir. Programlı bazal burada görünmez.")
            }
        }
        .navigationTitle("İnsülin kayıtları")
        .navigationBarTitleDisplayMode(.inline)
    }
}

private struct BolusRow: View {
    let bolus: Bolus
    let label: String

    var body: some View {
        VStack(alignment: .leading) {
            Text("\(formatClock(bolus.time)) · \(label)").font(.subheadline).foregroundStyle(.secondary)
            Text(bolus.amountText)
            if let app = bolus.enteredBy { Text(app).font(.footnote).foregroundStyle(.secondary) }
        }
        .accessibilityElement(children: .combine)
    }
}

private struct BasalRow: View {
    let basal: Basal
    let label: String

    var body: some View {
        VStack(alignment: .leading) {
            Text("\(formatClock(basal.start))–\(basal.end.map { formatClock($0) } ?? "sürüyor") · \(label)")
                .font(.subheadline).foregroundStyle(.secondary)
            Text(basal.rateText)
        }
        .accessibilityElement(children: .combine)
    }
}
