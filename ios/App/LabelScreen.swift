import BakimCore
import CoreImage
import PhotosUI
import SwiftUI
import Vision

/// Etiketten okunanı gösterir; kişi karşılaştırıp onaylamadan hiçbir sayı kullanılmaz.
struct LabelScreen: View {
    let model: DayModel
    let label: LabelEntry
    @State private var gallery: PhotosPickerItem?
    @State private var camera = false
    @FocusState private var focus: Field?

    private enum Field: Hashable { case name, carbs, portion }
    private var unit: String { label.draft.measure.rawValue }

    var body: some View {
        Page {
            VStack(alignment: .leading, spacing: 20) {
                SheetHeader(title: tr("Besin etiketi"), closeLabel: tr("Tahmine dön")) { model.closeMeal() }
                VStack(alignment: .leading, spacing: 16) {
                    photo
                    fields
                    ForEach(label.draft.doubts(label.reading), id: \.self) { doubt in Notice { WarningText(doubt.text) } }
                    Toggle(tr("Besinlerime kaydet; bir daha fotoğraf çekmeden listeden seçeyim"), isOn: bind(\.keep)).type(.body)
                    note(tr("Okuma yanlış olabilir. Sayıyı, sütununu ve porsiyonu etiketle karşılaştırın."))
                }
                .padding(.horizontal, 20)
            }
        }
        .scrollDismissesKeyboard(.interactively)
        .safeAreaInset(edge: .bottom, spacing: 0) {
            SubmitBar(title: tr("Etiketle karşılaştırdım, ekle"), message: model.message, enabled: true) {
                focus = nil
                Task { await model.addLabel() }
            }
        }
        .disabled(model.busy)
        .interactiveDismissDisabled()
        .fullScreenCover(isPresented: $camera) {
            CameraView { image in
                camera = false
                guard let image else { return }
                read { image.jpegData(compressionQuality: 0.95) }
            }
            .ignoresSafeArea()
        }
        // Klavye açılınca yükselen uyarı, düzeltilecek alanı örtmesin.
        .onChange(of: focus) { _, field in if field != nil { model.clearMessage() } }
        .onChange(of: gallery) { _, item in
            guard let item else { return }
            // Aynı fotoğraf yeniden seçilebilsin.
            gallery = nil
            read { try? await item.loadTransferable(type: Data.self) }
        }
    }

    private func read(_ load: @escaping @MainActor () async -> Data?) {
        Task {
            await model.readLabel {
                guard let data = await load() else { return nil }
                return await Task.detached { readPhoto(data) }.value
            }
        }
    }

    private func note(_ text: String) -> some View {
        Text(text).type(.secondary).foregroundStyle(Palette.textMuted)
    }

    /// Klavye, ekran kalkarken alana son kez yazabilir; değer her zaman modeldekinden türetilir.
    private func bind<Value>(_ path: WritableKeyPath<LabelEntry, Value>) -> Binding<Value> {
        Binding { label[keyPath: path] } set: { value in edit { $0[keyPath: path] = value } }
    }

    private func edit(_ change: (inout LabelEntry) -> Void) {
        guard var next = model.meal?.label else { return }
        change(&next)
        model.change(label: next)
    }

    @ViewBuilder
    private var photo: some View {
        // Simülatörde ve bazı iPad'lerde kamera yoktur.
        if UIImagePickerController.isSourceTypeAvailable(.camera) {
            Button(model.busy ? tr("Lütfen bekleyin…") : tr("Etiketin fotoğrafını çek")) {
                focus = nil
                camera = true
            }
            .buttonStyle(PrimaryButtonStyle())
        }
        PhotosPicker(selection: $gallery, matching: .images) { Text(tr("Galeriden seç")) }
            .buttonStyle(SecondaryButtonStyle())
        // Okunan etiket geldikten sonra alanlar yukarıda kalsın diye açıklama kalkar.
        if label.strip == nil { note(tr("Fotoğraf telefonda okunur; hiçbir yere gönderilmez ve saklanmaz. Besin değerleri tablosunu düz ve yakından çekin. İsterseniz fotoğraf çekmeden yazabilirsiniz.")) }
        if let image = label.strip.flatMap(UIImage.init(data:)) {
            Image(uiImage: image)
                .resizable()
                .scaledToFit()
                .frame(maxWidth: .infinity, maxHeight: 200)
                .clipShape(RoundedRectangle(cornerRadius: Corner.control, style: .continuous))
                .accessibilityLabel(label.reading == nil ? tr("Çekilen etiket") : tr("Etiketin karbonhidrat satırı"))
        }
        if let reading = label.reading { note(tr("Okunan satır: \"{0}\"", reading.line)) }
    }

    @ViewBuilder
    private var fields: some View {
        field(tr("Besinin adı"), Binding { label.draft.name } set: { text in edit { $0.draft.name = String(text.prefix(100)) } }, .name)
            .autocorrectionDisabled()
        field(tr("Etiketteki karbonhidrat (g)"), bind(\.draft.carbs), .carbs).keyboardType(.decimalPad)
        Text(tr("Bu sayı ne kadarı için?")).type(.bodyStrong).accessibilityHidden(true)
        Segments(label: tr("Bu sayı ne kadarı için?"), options: [(LabelBasis?.some(.per100), tr("100 {0} için", unit)), (.some(.portion), tr("Bir porsiyon için"))],
                 selection: Binding { label.draft.basis } set: { basis in
                     guard let basis else { return }
                     edit { $0.draft.change(to: basis, $0.reading) }
                 })
        field(label.draft.basis == .portion ? tr("Bir porsiyon ({0})", unit) : tr("Bir porsiyon ({0}), varsa", unit), bind(\.draft.portion), .portion).keyboardType(.decimalPad)
        if label.draft.basis == .portion, let carbs = label.draft.per100 {
            note(tr("100 {0} içinde {1} g karbonhidrat eder.", unit, formatNumber((carbs * 10).rounded() / 10)))
        }
        Text(tr("Ölçü")).type(.bodyStrong).accessibilityHidden(true)
        Segments(label: tr("Ölçü"), options: [(FoodUnit.g, tr("gram")), (.ml, tr("mililitre"))], selection: bind(\.draft.measure))
    }

    private func field(_ title: String, _ text: Binding<String>, _ which: Field) -> some View {
        InputField(label: title, focused: focus == which) {
            TextField(title, text: text, prompt: Text(verbatim: "")).focused($focus, equals: which).accessibilityLabel(title)
        }
    }
}

/// Fotoğrafı telefonun içinde okur. Küçük yazı seçilsin diye öğün fotoğrafından büyük tutulur. Açılamaz veya okunamazsa nil.
private func readPhoto(_ data: Data) -> LabelPhoto? {
    guard let jpeg = smallJpeg(data, pixels: 2400), let taken = UIImage(data: jpeg)?.cgImage, let seen = recognize(taken) else { return nil }
    let turns = quarterTurns(seen)
    if turns == 0 { return photo(taken, seen) }
    guard let upright = straighten(taken, turns), let words = recognize(upright) else { return nil }
    return photo(upright, words)
}

private func photo(_ image: CGImage, _ words: [LabelWord]) -> LabelPhoto {
    let picture = UIImage(cgImage: image)
    return LabelPhoto(words: words) { reading in
        guard let image = picture.cgImage else { return nil }
        let width = Double(image.width), height = Double(image.height)
        let top = min(max(reading?.top ?? 0, 0), height - 1), bottom = max(min(reading?.bottom ?? height, height), top + 1)
        let left = min(max(reading?.left ?? 0, 0), width - 1), right = max(min(reading?.right ?? width, width), left + 1)
        let part = image.cropping(to: CGRect(x: left, y: top, width: right - left, height: bottom - top))
        return part.flatMap { UIImage(cgImage: $0).jpegData(compressionQuality: 0.9) }
    }
}

/// Satır satır okunur, sözcük sözcük yerleştirilir; sayının hangi sütunda olduğu buradan bulunur.
private func recognize(_ image: CGImage) -> [LabelWord]? {
    let request = VNRecognizeTextRequest()
    request.recognitionLevel = .accurate
    request.recognitionLanguages = ["tr-TR", "en-US"]
    // Sözlük düzeltmesi sayı ve birimleri bozabilir.
    request.usesLanguageCorrection = false
    guard (try? VNImageRequestHandler(cgImage: image).perform([request])) != nil else { return nil }
    let width = Double(image.width), height = Double(image.height)
    return (request.results ?? []).flatMap { line -> [LabelWord] in
        guard let text = line.topCandidates(1).first else { return [] }
        return text.string.split(separator: " ").compactMap { word in
            guard let box = try? text.boundingBox(for: word.startIndex..<word.endIndex) else { return nil }
            // Vision'da y aşağıdan yukarı artar.
            func point(_ a: CGPoint, _ b: CGPoint) -> (x: Double, y: Double) { ((a.x + b.x) / 2 * width, (1 - (a.y + b.y) / 2) * height) }
            let start = point(box.topLeft, box.bottomLeft), end = point(box.topRight, box.bottomRight)
            let tall = hypot((box.topLeft.x - box.bottomLeft.x) * width, (box.topLeft.y - box.bottomLeft.y) * height)
            return LabelWord(String(word), x0: start.x, y0: start.y, x1: end.x, y1: end.y, h: tall)
        }
    }
}

/// Saat yönünde `turns` çeyrek dönmüş yazıyı düzeltir.
private func straighten(_ image: CGImage, _ turns: Int) -> CGImage? {
    let upright = CIImage(cgImage: image).oriented(turns == 1 ? .left : turns == 2 ? .down : .right)
    return CIContext().createCGImage(upright, from: upright.extent)
}
