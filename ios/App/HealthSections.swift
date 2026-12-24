import BakimCore
import SwiftUI

/// Bakım'daki "Tıbbi belgeler" ve "Sağlık verileri" bölümleri.
struct HealthSections: View {
    let model: HealthModel
    @State private var removing: String?

    var body: some View {
        documents
        measures
    }

    private var documents: some View {
        CareSection(title: "Tıbbi belgeler", action: model.write ? "Belge ekle" : nil, perform: { model.addDocument() }) {
            if let failure = model.failure {
                Notice { WarningText(failure) }
                Button("Belgeleri yeniden yükle") { Task { await model.load() } }.buttonStyle(SecondaryButtonStyle())
            }
            if let view = model.view {
                if view.documents.isEmpty {
                    muted("ÇÖZGER raporu, ilaç ve sensör raporu, tahlil sonucu gibi belgelerin fotoğrafını veya PDF'ini ekleyin. Süresi dolmadan önce uyarı çıkar.")
                }
                ForEach(view.documents, id: \.id) { document in
                    CareRow(title: document.title, about: about(document), value: document.validUntil.map(formatDate), status: document.validity,
                            urgent: document.urgent, action: document.editable == true || !model.write ? { model.edit(document) } : nil)
                }
                if model.write { muted("Başka uygulamadaki belgeyi “Paylaş” düğmesiyle Bakım Günlüğü'ne göndererek de ekleyebilirsiniz.") }
            } else if model.failure == nil {
                muted("Yükleniyor…")
            }
        }
    }

    private func about(_ document: HealthDocument) -> String {
        [document.institution, document.issued.map(formatDate), document.files.isEmpty ? "Dosya yok" : "\(document.files.count) dosya"]
            .compactMap { $0 }.joined(separator: "\n")
    }

    private var measures: some View {
        CareSection(title: "Sağlık verileri", action: model.write ? "Değer ekle" : nil, perform: { model.addMeasure() }) {
            if let view = model.view {
                if view.series.isEmpty { muted("Boy, kilo, tansiyon ve tahlil değerlerini ekleyin.") }
                ForEach(measureGroups, id: \.code) { group in
                    let list = view.series.filter { $0.group == group.code }
                    if !list.isEmpty {
                        Text(group.title).type(.bodyStrong).padding(.top, 8).accessibilityAddTraits(.isHeader)
                        ForEach(list, id: \.key) { series in
                            CareRow(title: series.name, about: series.about, value: series.latest, status: series.range.flatMap { rangeTexts[$0] },
                                    urgent: series.outside) { model.open(series) }
                        }
                    }
                }
                if view.series.contains(where: { $0.range != nil }) {
                    muted("Aralık, sizin tahlil raporundan yazdığınız aralıktır; değerin ne anlama geldiğini söylemez.")
                }
                if model.day.personal, model.write { phone(view) }
            }
        }
    }

    @ViewBuilder
    private func phone(_ view: HealthView) -> some View {
        if AppleHealth.available {
            Button(model.busy ? "Aktarılıyor…" : "Apple Sağlık'tan aktar") {
                Task { await model.importFrom(AppleHealth.name, days: AppleHealth.days) { await AppleHealth.read() } }
            }
            .buttonStyle(SecondaryButtonStyle())
            .disabled(model.busy)
            muted("Son \(AppleHealth.days) günün kilo, boy, tansiyon, dinlenme nabzı, adım, hareket ve uyku verisini alır. Şeker, insülin ve karbonhidrat iki kez sayılmasın diye alınmaz.")
        }
        if model.form == nil, let message = model.message { Notice { WarningText(message) } }
        ForEach(view.sources, id: \.self) { source in
            Button("\(source): aktarılanları sil") { removing = source }
                .buttonStyle(SecondaryButtonStyle())
                .disabled(model.busy)
                .confirmationDialog("Aktarılan veriler silinsin mi?", isPresented: Binding { removing == source } set: { if !$0 { removing = nil } }, titleVisibility: .visible) {
                    Button("Evet, sil", role: .destructive) { Task { await model.deleteImported(source) } }
                    Button("Hayır, kalsın", role: .cancel) {}
                } message: {
                    Text("Aktarılan bütün değerler günlükten kalıcı olarak silinir. Telefondaki kayıtlar kalır.")
                }
        }
    }
}
