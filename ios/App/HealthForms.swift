import BakimCore
import PhotosUI
import QuickLook
import SwiftUI
import UniformTypeIdentifiers
import VisionKit

/// Belge ve ölçü formları ile bir ölçünün geçmişi.
struct HealthFormSheet: View {
    let model: HealthModel
    /// Ekran kapanırken modeldeki form silinmiştir; son hali görünür kalsın.
    @State private var opened: HealthForm?
    @State private var asking = false
    @State private var removing: StoredFile?
    @State private var photos: [PhotosPickerItem] = []
    @State private var choosing = false
    @State private var scanning = false
    @State private var preview: URL?

    var body: some View {
        ZStack {
            if model.day.signedOut { DiarySignIn(model: model.day) { model.close() } } else if let form = model.form ?? opened { page(form) }
        }
        .onChange(of: model.form, initial: true) { if let form = model.form { opened = form } }
        // Yazılanlar yanlışlıkla aşağı kaydırınca kaybolmasın.
        .interactiveDismissDisabled()
    }

    private func page(_ form: HealthForm) -> some View {
        Page {
            VStack(alignment: .leading, spacing: 20) {
                SheetHeader(title: title(form), closeLabel: closeLabel(form)) { model.close() }
                VStack(alignment: .leading, spacing: 20) {
                    switch form {
                    case .document(let draft):
                        if model.write { sample; document(draft) } else { details(draft) }
                    case .measure(let draft): sample; measure(draft)
                    case .series(let series): history(series)
                    }
                }
                .padding(.horizontal, 20)
            }
        }
        .scrollDismissesKeyboard(.interactively)
        .safeAreaInset(edge: .bottom, spacing: 0) {
            if case .series(let series) = form {
                if model.write, model.view?.measureType(series.type) != nil {
                    SubmitBar(title: tr("Yeni değer ekle"), message: nil, enabled: true) { model.addMeasure(series.type) }
                }
            } else if !model.write {
                if let message = model.message { Notice { WarningText(message) }.padding(20) }
            } else {
                SubmitBar(title: model.busy ? tr("Lütfen bekleyin…") : tr("Kaydet"), message: model.message, enabled: true) { Task { await model.save() } }
            }
        }
        .disabled(model.busy)
        .fullScreenCover(isPresented: $scanning) {
            DocumentScanner { pdf in
                scanning = false
                if let pdf { Task { await model.add { [PickedFile(name: tr("Taranan belge"), data: pdf)] } } }
            }
            .ignoresSafeArea()
        }
        .fileImporter(isPresented: $choosing, allowedContentTypes: [.pdf, .image], allowsMultipleSelection: true) { result in
            guard case .success(let urls) = result, !urls.isEmpty else { return }
            Task { await model.add { await Task.detached { urls.map(pickedFile) }.value } }
        }
        .onChange(of: photos) { _, items in
            guard !items.isEmpty else { return }
            // Aynı fotoğraf yeniden seçilebilsin.
            photos = []
            Task {
                await model.add {
                    var files: [PickedFile] = []
                    for item in items { files.append(PickedFile(name: tr("Fotoğraf"), data: try? await item.loadTransferable(type: Data.self))) }
                    return files
                }
            }
        }
        .quickLookPreview($preview)
        .onChange(of: preview) { if preview == nil { OpenedDocument.clear() } }
    }

    @ViewBuilder
    private var sample: some View {
        if !model.day.personal { Notice { WarningText(tr("Örnek kip: giriş koruması yok. Gerçek belge veya sağlık verisi eklemeyin.")) } }
    }

    private func title(_ form: HealthForm) -> String {
        switch form {
        case .document(let draft): draft.editing ? tr("Belge") : tr("Belge ekle")
        case .measure(let draft): draft.editing ? tr("Değeri düzelt") : tr("Değer ekle")
        case .series(let series): series.name
        }
    }

    private func closeLabel(_ form: HealthForm) -> String {
        if case .series = form { tr("Kapat") } else if !model.write { tr("Kapat") } else { tr("Vazgeç") }
    }

    // MARK: Belge

    /// Kayıt ekleme izni olmayan kişi belgeyi yalnız okur.
    @ViewBuilder
    private func details(_ draft: DocumentDraft) -> some View {
        Text(draft.title.isEmpty ? model.view?.documentType(draft.type)?.name ?? "" : draft.title).type(.section)
        ForEach(Array(draft.stored.enumerated()), id: \.element.id) { index, file in openButton(index, file) }
        if let issued = draft.issued { Text(tr("Belge tarihi: {0}", formatDate(issued))).type(.body) }
        if let end = draft.validUntil { Text(tr("Geçerlilik bitişi: {0}", formatDate(end))).type(.body) }
        if !draft.institution.isEmpty { Text(tr("Kurum: {0}", draft.institution)).type(.body) }
        if !draft.notes.isEmpty { Text(tr("Not: {0}", draft.notes)).type(.body) }
    }

    private func openButton(_ index: Int, _ file: StoredFile) -> some View {
        Button(tr("{0}. dosyayı aç ({1})", index + 1, file.type == NewFile.pdf ? "PDF" : tr("fotoğraf"))) {
            Task {
                guard let data = await model.read(file) else { return }
                preview = OpenedDocument.write(data, type: file.type)
            }
        }
        .buttonStyle(SecondaryButtonStyle())
    }

    @ViewBuilder
    private func document(_ draft: DocumentDraft) -> some View {
        let kind = model.view?.documentType(draft.type)
        PickRow(label: tr("Belge türü"), names: (model.view?.documentTypes ?? []).map { ($0.code, $0.name) }, selection: bind(draft, \.type))
        if let hint = kind?.hint { muted(hint) }
        ForEach(Array(draft.stored.enumerated()), id: \.element.id) { index, file in
            HStack(spacing: 12) {
                openButton(index, file)
                SquareButton(symbol: "trash", label: tr("{0}. dosyayı sil", index + 1)) { removing = file }
            }
            .confirmationDialog(tr("Dosya silinsin mi?"), isPresented: Binding { removing == file } set: { if !$0 { removing = nil } }, titleVisibility: .visible) {
                Button(tr("Evet, sil"), role: .destructive) { Task { await model.delete(file) } }
                Button(tr("Hayır, kalsın"), role: .cancel) {}
            } message: {
                Text(tr("Bu dosya kalıcı olarak silinir ve geri alınamaz."))
            }
        }
        ForEach(draft.added, id: \.id) { file in
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 1) {
                    Text(file.name).type(.bodyStrong)
                    muted(tr("Kaydedince gönderilir"))
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                SquareButton(symbol: "xmark", label: tr("{0}: çıkar", file.name)) { edit { $0.remove(file) } }
            }
        }
        VStack(spacing: 8) {
            // Simülatörde ve bazı iPad'lerde tarayıcı yoktur.
            if VNDocumentCameraViewController.isSupported {
                Button(tr("Belgeyi tara")) { scanning = true }.buttonStyle(SecondaryButtonStyle())
            }
            PhotosPicker(selection: $photos, maxSelectionCount: DocumentDraft.maxFiles, matching: .images) { Text(tr("Galeriden seç")) }
                .buttonStyle(SecondaryButtonStyle())
            Button(tr("PDF veya dosya seç")) { choosing = true }.buttonStyle(SecondaryButtonStyle())
        }
        TextRow(label: tr("Adı, farklıysa"), text: bind(draft, \.title), prompt: kind?.name ?? "")
        OptionalDay(label: tr("Belge tarihi"), day: bind(draft, \.issued), today: model.view?.today ?? "")
        OptionalDay(label: tr("Geçerlilik bitişi"), day: bind(draft, \.validUntil), today: model.view?.today ?? "")
        muted(tr("Süresiz belgede bitişi kapalı bırakın."))
        PickRow(label: tr("Ne zaman hatırlatılsın?"), names: noticeOptions(kind, chosen: draft.noticeDays),
                selection: Binding { draft.noticeDays == kind?.noticeDays ? "" : draft.noticeDays.map(String.init) ?? "" } set: { value in edit { $0.noticeDays = Int(value) } })
        muted(tr("Bildirim, telefon hatırlatmaları açıksa gelir; 30 ve 7 gün kala ve son gün yinelenir."))
        TextRow(label: tr("Kurum"), text: bind(draft, \.institution))
        TextRow(label: tr("Not"), text: bind(draft, \.notes), limit: 500)
        if draft.editing { deleteButton(tr("Belgeyi sil"), tr("Belge silinsin mi?"), tr("Belge ve bütün dosyaları kalıcı olarak silinir ve geri alınamaz.")) }
    }

    private func bind<Value>(_ draft: DocumentDraft, _ path: WritableKeyPath<DocumentDraft, Value> & Sendable) -> Binding<Value> {
        Binding { draft[keyPath: path] } set: { value in edit { $0[keyPath: path] = value } }
    }

    private func edit(_ change: (inout DocumentDraft) -> Void) {
        guard case .document(var next) = model.form else { return }
        change(&next)
        model.change(.document(next))
    }

    // MARK: Ölçü

    @ViewBuilder
    private func measure(_ draft: MeasureDraft) -> some View {
        let kind = model.view?.measureType(draft.type)
        PickRow(label: tr("Ne ölçüldü?"), names: (model.view?.measureTypes ?? []).map { ($0.code, $0.name) }, selection: bind(draft, \.type))
        if kind?.group == "lab" {
            muted(tr("HbA1c sonucunu “Düzenli kontroller” bölümünden ekleyin.{0}", (draft.other ? "" : tr(" Raporunuzdaki birim farklıysa “Diğer tahlil” seçin."))))
        }
        if draft.other {
            TextRow(label: tr("Tahlilin adı"), text: bind(draft, \.name))
            TextRow(label: tr("Birimi"), text: bind(draft, \.unit), limit: 20)
        }
        let unit = kind?.unit ?? ""
        TextRow(label: draft.pressure ? tr("Büyük tansiyon (mmHg)") : unit.isEmpty ? tr("Değer") : tr("Değer ({0})", unit), text: bind(draft, \.value), keyboard: .decimalPad)
        if draft.pressure { TextRow(label: tr("Küçük tansiyon (mmHg)"), text: bind(draft, \.value2), keyboard: .numberPad) }
        if kind?.group == "lab" {
            HStack(alignment: .bottom, spacing: 12) {
                TextRow(label: tr("Aralığın altı"), text: bind(draft, \.low), keyboard: .decimalPad)
                TextRow(label: tr("Aralığın üstü"), text: bind(draft, \.high), keyboard: .decimalPad)
            }
            muted(tr("Referans aralığı laboratuvara ve yaşa göre değişir; raporunuzda yazanı girin veya boş bırakın."))
        }
        DatePicker(tr("Tarih"), selection: Binding { noon(draft.day) } set: { bind(draft, \.day).wrappedValue = turkeyDay($0) },
                   in: ...noon(model.view?.today ?? draft.day), displayedComponents: .date)
            .pickerRow()
            .turkishPicker()
        if draft.editing { deleteButton(tr("Kaydı sil"), tr("Kayıt silinsin mi?"), tr("Bu kayıt kalıcı olarak silinir ve geri alınamaz.")) }
    }

    private func bind<Value>(_ draft: MeasureDraft, _ path: WritableKeyPath<MeasureDraft, Value> & Sendable) -> Binding<Value> {
        Binding { draft[keyPath: path] } set: { value in
            guard case .measure(var next) = model.form else { return }
            next[keyPath: path] = value
            model.change(.measure(next))
        }
    }

    private func history(_ series: HealthSeries) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            ForEach(series.values, id: \.id) { measure in
                CareRow(title: formatDate(measure.day), about: [measure.source, measure.limits].compactMap { $0 }.joined(separator: "\n"),
                        value: measure.amount(series.unit), action: model.write && measure.editable == true ? { model.edit(measure) } : nil)
            }
        }
        .card()
    }

    private func deleteButton(_ label: String, _ question: String, _ detail: String) -> some View {
        Button(label) { asking = true }
            .buttonStyle(SecondaryButtonStyle())
            .confirmationDialog(question, isPresented: $asking, titleVisibility: .visible) {
                Button(tr("Evet, sil"), role: .destructive) { Task { await model.delete() } }
                Button(tr("Hayır, kalsın"), role: .cancel) {}
            } message: {
                Text(detail)
            }
    }
}

private func noon(_ day: String) -> Date { date("\(day)T12:00:00+03:00") }

private struct TextRow: View {
    let label: String
    @Binding var text: String
    var keyboard = UIKeyboardType.default
    var prompt = ""
    var limit = 100
    @FocusState private var focused: Bool

    var body: some View {
        InputField(label: label, focused: focused) {
            TextField(label, text: Binding { text } set: { text = String($0.prefix(limit)) }, prompt: Text(verbatim: prompt))
                .accessibilityLabel(label)
                .keyboardType(keyboard)
                .submitLabel(.done)
                .focused($focused)
        }
        if limit == 500 { DictateNote(text: $text, limit: limit) }
    }
}

/// Uzun adlar da sığsın diye etiket üstte, seçim altta durur.
private struct PickRow: View {
    let label: String
    let names: [(code: String, name: String)]
    @Binding var selection: String

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(label).type(TypeStyle(size: 15, weight: .semibold)).accessibilityHidden(true)
            Picker(label, selection: $selection) { ForEach(names, id: \.code) { Text($0.name).tag($0.code) } }
                .labelsHidden()
                .accessibilityLabel(label)
                .frame(maxWidth: .infinity, alignment: .leading)
                .pickerRow()
                .rowCard()
        }
    }
}

private struct OptionalDay: View {
    let label: String
    @Binding var day: String?
    let today: String

    var body: some View {
        VStack(spacing: 0) {
            Toggle(label, isOn: Binding { day != nil } set: { day = $0 ? today : nil }).pickerRow()
            if let day {
                DatePicker(tr("{0}: gün", label), selection: Binding { noon(day) } set: { self.day = turkeyDay($0) }, displayedComponents: .date).pickerRow()
            }
        }
        .turkishPicker()
    }
}
