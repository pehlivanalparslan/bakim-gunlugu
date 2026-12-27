import BakimCore
import ImageIO
import PhotosUI
import SwiftUI
import UniformTypeIdentifiers

/// Fotoğraftan veya listeden karbonhidrat tahmini. Kayıt eklemez; sonucu forma yazar.
struct MealScreen: View {
    let model: DayModel
    let meal: MealEstimate
    @State private var query = ""
    @State private var gallery: PhotosPickerItem?
    @State private var camera = false
    @State private var removing: Food?
    @FocusState private var focus: Field?

    private enum Field: Hashable { case amount(Int), search }

    var body: some View {
        if let label = meal.label { LabelScreen(model: model, label: label) } else { estimate }
    }

    private var estimate: some View {
        Page {
            VStack(alignment: .leading, spacing: 20) {
                SheetHeader(title: tr("Karbonhidrat tahmini"), closeLabel: tr("Forma dön")) { model.closeMeal() }
                VStack(alignment: .leading, spacing: 16) {
                    if meal.table.photo != .none { photo }
                    Button(tr("Paketli besinin etiketini oku")) {
                        focus = nil
                        model.openLabel()
                    }
                    .buttonStyle(SecondaryButtonStyle())
                    if meal.test {
                        Notice {
                            VStack(alignment: .leading, spacing: 4) {
                                Text(tr("Test verisi.")).fontWeight(.semibold)
                                Text(tr("Fotoğraf sonucu uydurmadır, fotoğrafınıza bakılmadı. Bu sayıyla insülin yapmayın."))
                            }
                        }
                    }
                    ForEach(Array(meal.picks.enumerated()), id: \.offset) { index, pick in card(pick, index) }
                    search
                    if query.isEmpty && !meal.table.own.isEmpty { own }
                    if !meal.picks.isEmpty {
                        note(tr("Yağ, sos ve tarif farkı fotoğrafta görünmez. Mutfak terazisiyle tartmak aralığı en çok daraltan adımdır. Buradan insülin dozu hesaplanmaz."))
                    }
                }
                .padding(.horizontal, 20)
            }
        }
        .scrollDismissesKeyboard(.interactively)
        .safeAreaInset(edge: .bottom, spacing: 0) {
            VStack(spacing: 0) {
                if let total = meal.total {
                    Text(tr("≈ {0} g, {1} g arası olabilir", total.amount, total.range))
                        .type(.section)
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 20)
                        .padding(.top, 12)
                        .frame(maxWidth: .infinity)
                        .background(Palette.background)
                }
                SubmitBar(title: tr("Tahmini forma yaz"), message: model.message, enabled: meal.total != nil) {
                    focus = nil
                    model.useMeal()
                }
            }
        }
        .disabled(model.busy)
        .interactiveDismissDisabled()
        .alert(tr("{0} silinsin mi?", removing?.name ?? ""), isPresented: Binding { removing != nil } set: { if !$0 { removing = nil } }, presenting: removing) { food in
            Button(tr("Evet, sil"), role: .destructive) { Task { await model.delete(food: food) } }
            Button(tr("Hayır, kalsın"), role: .cancel) {}
        } message: { _ in Text(tr("Besinlerinizden silinir. Eklenmiş öğünler değişmez.")) }
        .fullScreenCover(isPresented: $camera) {
            CameraView { image in
                camera = false
                guard let image else { return }
                read { image.jpegData(compressionQuality: 0.95) }
            }
            .ignoresSafeArea()
        }
        .onChange(of: gallery) { _, item in
            guard let item else { return }
            // Aynı fotoğraf yeniden seçilebilsin.
            gallery = nil
            read { try? await item.loadTransferable(type: Data.self) }
        }
    }

    private func read(_ load: @escaping @MainActor () async -> Data?) {
        Task {
            await model.readPhoto {
                guard let data = await load() else { return nil }
                return await Task.detached { smallJpeg(data) }.value
            }
        }
    }

    private func note(_ text: String) -> some View {
        Text(text).type(.secondary).foregroundStyle(Palette.textMuted)
    }

    // MARK: Fotoğraf

    @ViewBuilder
    private var photo: some View {
        // Simülatörde ve bazı iPad'lerde kamera yoktur.
        if UIImagePickerController.isSourceTypeAvailable(.camera) {
            Button(model.busy ? tr("Fotoğraf inceleniyor…") : tr("Fotoğraf çek")) {
                focus = nil
                camera = true
            }
            .buttonStyle(PrimaryButtonStyle())
        }
        PhotosPicker(selection: $gallery, matching: .images) { Text(tr("Galeriden seç")) }
            .buttonStyle(SecondaryButtonStyle())
        note(tr("{0} Tabağın tamamını, yanında çatal veya kaşıkla çekin.", (meal.table.photo == .test
              ? tr("Fotoğraf tanıma servisi henüz bağlı değil; fotoğrafa bakılmaz, uydurma test sonucu gelir.")
              : tr("Fotoğraf incelenmek için Anthropic'in Claude servisine gönderilir; günlükte saklanmaz."))))
        if let image = meal.photo.flatMap(UIImage.init(data:)) {
            Color.clear
                .frame(height: 220)
                .overlay { Image(uiImage: image).resizable().scaledToFill() }
                .clipShape(RoundedRectangle(cornerRadius: Corner.card, style: .continuous))
                .overlay { if model.busy { ProgressView().controlSize(.large) } }
                .accessibilityElement()
                .accessibilityLabel(tr("Seçilen öğün fotoğrafı"))
        }
    }

    // MARK: Yiyecekler

    private func card(_ pick: FoodPick, _ index: Int) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 12) {
                Text(pick.name).sectionTitle()
                Spacer(minLength: 0)
                SquareButton(symbol: "xmark", label: tr("{0}: çıkar", pick.name)) {
                    focus = nil
                    var next = meal.picks
                    next.remove(at: index)
                    model.change(picks: next)
                }
            }
            InputField(label: tr("Miktar"), focused: focus == .amount(index)) {
                TextField(tr("Miktar"), text: Binding { pick.amount } set: { text in change(index) { $0.amount = text } }, prompt: Text(verbatim: ""))
                    .keyboardType(.decimalPad)
                    .focused($focus, equals: .amount(index))
                    .accessibilityLabel(tr("{0}: miktar", pick.name))
            }
            Menu {
                ForEach(pick.units, id: \.self) { unit in
                    Button(unit.label(pick.measure)) { change(index) { $0.change(to: unit) } }
                }
            } label: {
                HStack {
                    Text(pick.unit.label(pick.measure)).multilineTextAlignment(.leading)
                    Spacer()
                    Image(systemName: "chevron.up.chevron.down").foregroundStyle(Palette.textMuted).accessibilityHidden(true)
                }
                .type(.bodyStrong)
                .foregroundStyle(Palette.text)
                .padding(.horizontal, 14)
                .frame(minHeight: 52)
                .overlay { RoundedRectangle(cornerRadius: Corner.control, style: .continuous).strokeBorder(Palette.textMuted) }
                .contentShape(Rectangle())
            }
            .accessibilityLabel(tr("{0}: birim, {1}", pick.name, pick.unit.label(pick.measure)))
            note(pick.estimate(meal.table).map { tr("{0} g karbonhidrat ({1} g)", $0.amount, $0.range) } ?? tr("Miktarı sayı olarak yazın."))
        }
        .card()
    }

    /// Kart ekrandan kalkarken klavye alana son kez yazabilir.
    private func change(_ index: Int, _ edit: (inout FoodPick) -> Void) {
        var next = model.meal?.picks ?? []
        guard next.indices.contains(index) else { return }
        edit(&next[index])
        model.change(picks: next)
    }

    /// Kişinin etiketten kaydettikleri; dokununca tahmine eklenir.
    private var own: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(tr("Besinlerim")).sectionTitle()
            ForEach(meal.table.own, id: \.id) { food in
                HStack(spacing: 12) {
                    Button { model.change(picks: meal.picks + [FoodPick(food)]) } label: {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(food.name).type(.bodyStrong).multilineTextAlignment(.leading)
                            note(tr("100 {0}: {1} g", food.unit.rawValue, formatNumber(food.carbsPer100g)))
                        }
                        .frame(maxWidth: .infinity, minHeight: 52, alignment: .leading)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(tr("{0}: ekle", food.name))
                    SquareButton(symbol: "xmark", label: tr("{0}: listeden sil", food.name)) { removing = food }
                }
            }
        }
        .card()
    }

    @ViewBuilder
    private var search: some View {
        InputField(label: tr("Listeden yiyecek ekle"), focused: focus == .search) {
            TextField(tr("Listeden yiyecek ekle"), text: $query, prompt: Text(tr("Örneğin pilav")))
                .accessibilityLabel(tr("Listeden yiyecek ekle"))
                .autocorrectionDisabled()
                .submitLabel(.done)
                .focused($focus, equals: .search)
        }
        if !query.trimmingCharacters(in: .whitespaces).isEmpty {
            let found = meal.table.search(query)
            if found.isEmpty {
                note(tr("Listede yok. Karbonhidratı paketinden veya bir besin tablosundan forma yazabilirsiniz."))
            } else {
                VStack(spacing: 0) {
                    ForEach(found, id: \.id) { food in
                        Button {
                            model.change(picks: meal.picks + [FoodPick(food)])
                            query = ""
                            focus = nil
                        } label: {
                            HStack {
                                Text(food.name).multilineTextAlignment(.leading)
                                Spacer()
                                Image(systemName: "plus").foregroundStyle(Palette.accent).accessibilityHidden(true)
                            }
                            .type(.bodyStrong)
                            .padding(.horizontal, 16)
                            .frame(minHeight: 52)
                            .contentShape(Rectangle())
                            .rowLine()
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(tr("{0}: ekle", food.name))
                    }
                }
                .rowCard()
            }
        }
    }
}

/// Sistemin kamera ekranı; vazgeçilirse nil verir.
struct CameraView: UIViewControllerRepresentable {
    let done: (UIImage?) -> Void

    func makeUIViewController(context: Context) -> UIImagePickerController {
        let picker = UIImagePickerController()
        picker.sourceType = .camera
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ picker: UIImagePickerController, context: Context) {}

    func makeCoordinator() -> Coordinator { Coordinator(done: done) }

    final class Coordinator: NSObject, UIImagePickerControllerDelegate, UINavigationControllerDelegate {
        let done: (UIImage?) -> Void

        init(done: @escaping (UIImage?) -> Void) { self.done = done }

        func imagePickerController(_ picker: UIImagePickerController,
                                   didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey: Any]) {
            done(info[.originalImage] as? UIImage)
        }

        func imagePickerControllerDidCancel(_ picker: UIImagePickerController) { done(nil) }
    }
}

/// Uzun kenarı `pixels` piksele küçültür ve yeniden JPEG yapar; konum gibi fotoğraf bilgileri böylece sunucuya gitmez. Açılamazsa nil.
func smallJpeg(_ data: Data, pixels: Int = 1280) -> Data? {
    let options: [CFString: Any] = [
        kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceCreateThumbnailWithTransform: true,
        kCGImageSourceThumbnailMaxPixelSize: pixels,
    ]
    let out = NSMutableData()
    guard let source = CGImageSourceCreateWithData(data as CFData, nil),
          let image = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary),
          let target = CGImageDestinationCreateWithData(out, UTType.jpeg.identifier as CFString, 1, nil) else { return nil }
    CGImageDestinationAddImage(target, image, [kCGImageDestinationLossyCompressionQuality: 0.85] as CFDictionary)
    return CGImageDestinationFinalize(target) ? out as Data : nil
}
