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
    @State private var recipes: RecipeModel?
    /// Tarif penceresi kapanınca miktarı sorulacak tarif.
    @State private var chosen: FoodPick?
    /// Miktarı seçilen yiyecek.
    @State private var editing: FoodPick?
    /// Açık olan başlık.
    @State private var opened: String?
    @FocusState private var searching: Bool

    private var hasQuery: Bool { !query.trimmingCharacters(in: .whitespaces).isEmpty }

    var body: some View {
        if let label = meal.label { LabelScreen(model: model, label: label) } else { estimate }
    }

    private var estimate: some View {
        // Arama kutusu hep görünür; klavye açıkken altında olabildiğince çok sonuç kalsın diye arama sırasında başlık ve toplam gizlenir.
        // Kaydırılan bölümün dışındadır: liste değişirken yeniden kurulmaz, klavye ve odak kapanmaz.
        VStack(spacing: 0) {
            VStack(alignment: .leading, spacing: 14) {
                if !hasQuery { SheetHeader(title: tr("Karbonhidrat tahmini"), closeLabel: tr("Forma dön")) { model.closeMeal() } }
                search.padding(.horizontal, 20).padding(.top, hasQuery ? 12 : 0)
            }
            .padding(.bottom, 8)
            .frame(maxWidth: 640)
            .foregroundStyle(Palette.text)
            ScrollViewReader { list in
                Page {
                    VStack(alignment: .leading, spacing: 16) {
                        if hasQuery { results } else { chosenAndList }
                    }
                    .padding(.horizontal, 20)
                    .padding(.top, 16)
                    .id("liste")
                }
                .scrollDismissesKeyboard(.interactively)
                // Yazı değişince sonuçlar, arama bitince öğün baştan görünsün.
                .onChange(of: query) { list.scrollTo("liste", anchor: .top) }
            }
        }
        .background(Palette.background)
        .safeAreaInset(edge: .bottom, spacing: 0) { if !hasQuery && (!meal.picks.isEmpty || model.message != nil) { submit } }
        .disabled(model.busy)
        .interactiveDismissDisabled()
        .alert(tr("{0} silinsin mi?", removing?.name ?? ""), isPresented: Binding { removing != nil } set: { if !$0 { removing = nil } }, presenting: removing) { food in
            Button(tr("Evet, sil"), role: .destructive) { Task { await model.delete(food: food) } }
            Button(tr("Hayır, kalsın"), role: .cancel) {}
        } message: { _ in Text(tr("Besinlerinizden silinir. Eklenmiş öğünler değişmez.")) }
        .sheet(item: $editing) { pick in
            FoodEditor(pick: pick, table: meal.table, editing: meal.picks.contains { $0.id == pick.id }) {
                editing = nil
                put($0)
            } close: { editing = nil }
        }
        // Tarif ekranından gelen yiyecek; bu ekran açılırken ikinci pencere açılamaz.
        .task {
            guard meal.asked != nil else { return }
            try? await Task.sleep(for: .seconds(0.7))
            if let asked = model.takeAsked() { editing = asked }
        }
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

    @ViewBuilder
    private var chosenAndList: some View {
        if meal.table.photo != .none { photo }
        if meal.test {
            Notice {
                VStack(alignment: .leading, spacing: 4) {
                    Text(tr("Test verisi.")).fontWeight(.semibold)
                    Text(tr("Fotoğraf sonucu uydurmadır, fotoğrafınıza bakılmadı. Bu sayıyla insülin yapmayın."))
                }
            }
        }
        if !meal.picks.isEmpty { picks }
        browse
        if !meal.picks.isEmpty {
            note(tr("Yağ, sos ve tarif farkı fotoğrafta görünmez. Mutfak terazisiyle tartmak aralığı en çok daraltan adımdır. Buradan insülin dozu hesaplanmaz."))
        }
    }

    private var submit: some View {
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
                searching = false
                model.useMeal()
            }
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
                searching = false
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

    /// Öğüne eklenenler; dokununca miktarı değişir. Fotoğrafın bulduğu yiyecekler de buraya gelir.
    private var picks: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(tr("Öğündekiler")).sectionTitle()
            VStack(spacing: 0) {
                ForEach(meal.picks) { pick in
                    let carbs = pick.estimate(meal.table).map { tr("{0} g karbonhidrat ({1} g)", $0.amount, $0.range) } ?? tr("Miktarı sayı olarak yazın.")
                    row(pick.name, "\(pick.summary)\n\(carbs)", label: tr("{0}: miktarı değiştir", pick.name)) { editing = pick } button: {
                        SquareButton(symbol: "xmark", label: tr("{0}: çıkar", pick.name)) { model.remove(pick) }
                    }
                }
            }
            .rowCard()
        }
    }

    private var search: some View {
        InputField(label: tr("Listeden yiyecek ekle"), focused: searching) {
            HStack {
                TextField(tr("Listeden yiyecek ekle"), text: $query, prompt: Text(tr("Örneğin pilav")))
                    .accessibilityLabel(tr("Listeden yiyecek ekle"))
                    .autocorrectionDisabled()
                    .submitLabel(.done)
                    .focused($searching)
                if !query.isEmpty {
                    Button { query = "" } label: {
                        Image(systemName: "xmark.circle.fill").foregroundStyle(Palette.textMuted).frame(width: 44, height: 44).contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(tr("Aramayı temizle"))
                }
            }
        }
    }

    @ViewBuilder
    private var results: some View {
        let found = meal.table.search(query)
        if found.isEmpty {
            note(tr("Listede yok. Karbonhidratı paketinden veya bir besin tablosundan forma yazabilirsiniz."))
            labelButton
        } else {
            LazyVStack(spacing: 0) { foods(found) }.rowCard()
        }
    }

    /// Arama yazılmadığında: sık yenenler, kişinin kendi besinleri ve başlıklarıyla bütün liste.
    @ViewBuilder
    private var browse: some View {
        labelButton
        Button(tr("Tariflerden seç")) {
            searching = false
            if recipes == nil { recipes = RecipeModel(day: model) }
            recipes?.open()
        }
        .buttonStyle(SecondaryButtonStyle())
        // Aynı görünümde iki sheet, iOS 17'de birbirini bastırabilir.
        .sheet(isPresented: Binding { recipes?.opened == true } set: { if !$0 { recipes?.leave() } }, onDismiss: {
            (editing, chosen) = (chosen, nil)
        }) {
            if let recipes {
                RecipeSheet(model: recipes, add: {
                    chosen = FoodPick($0)
                    recipes.leave()
                }) { recipes.leave() }
            }
        }
        let eaten = meal.table.eaten(in: model.frequent)
        if !eaten.isEmpty { section(tr("Sık yenenler"), eaten) }
        if !meal.table.own.isEmpty {
            VStack(alignment: .leading, spacing: 10) {
                Text(tr("Besinlerim")).sectionTitle()
                VStack(spacing: 0) {
                    ForEach(meal.table.own, id: \.id) { food in
                        row(food.name, food.hint, label: tr("{0}: miktar seç", food.name)) { editing = FoodPick(food) } button: {
                            HStack(spacing: 8) {
                                SquareButton(symbol: "xmark", label: tr("{0}: listeden sil", food.name)) { removing = food }
                                plus(food)
                            }
                        }
                    }
                }
                .rowCard()
            }
        }
        let staples = meal.table.staples(besides: eaten)
        if !staples.isEmpty { section(tr("Temel yiyecekler"), staples) }
        VStack(alignment: .leading, spacing: 10) {
            Text(tr("Bütün yiyecekler")).sectionTitle()
            VStack(spacing: 0) {
                ForEach(meal.table.groups, id: \.self) { group in
                    let open = group == opened
                    Button { opened = open ? nil : group } label: {
                        HStack {
                            Text(group).type(.bodyStrong).multilineTextAlignment(.leading)
                            Spacer(minLength: 0)
                            Image(systemName: open ? "chevron.up" : "chevron.down").foregroundStyle(Palette.textMuted).accessibilityHidden(true)
                        }
                        .padding(.horizontal, 16)
                        .tall(52)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityValue(open ? tr("Açık") : tr("Kapalı"))
                    .rowLine()
                    if open { foods(meal.table.foods.filter { $0.group == group }) }
                }
            }
            .rowCard()
        }
    }

    private func section(_ title: String, _ list: [Food]) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(title).sectionTitle()
            VStack(spacing: 0) { foods(list) }.rowCard()
        }
    }

    private var labelButton: some View {
        Button(tr("Paketli besinin etiketini oku")) {
            searching = false
            model.openLabel()
        }
        .buttonStyle(SecondaryButtonStyle())
    }

    private func foods(_ foods: [Food]) -> some View {
        ForEach(foods, id: \.id) { food in
            row(food.name, food.hint, label: tr("{0}: miktar seç", food.name)) { editing = FoodPick(food) } button: { plus(food) }
        }
    }

    /// İlk porsiyonu hemen ekler; porsiyonu olmayan besinin miktarı sorulur.
    private func plus(_ food: Food) -> some View {
        SquareButton(symbol: "plus", label: tr("{0}: ekle", food.name)) {
            let pick = FoodPick(food)
            if pick.estimate(meal.table) == nil { editing = pick } else { put(pick) }
        }
    }

    private func put(_ pick: FoodPick) {
        model.put(pick)
        query = ""
        searching = false
        // Toplam ekranın altında değişir; VoiceOver kullanan da duysun.
        if let total = model.meal?.total {
            AccessibilityNotification.Announcement(tr("Öğün toplamı {0} g karbonhidrat", total.amount)).post()
        }
    }

    private func row<Extra: View>(_ name: String, _ detail: String, label: String, action: @escaping () -> Void, @ViewBuilder button: () -> Extra) -> some View {
        HStack(spacing: 12) {
            Button {
                searching = false
                action()
            } label: {
                VStack(alignment: .leading, spacing: 2) {
                    Text(name).type(.bodyStrong)
                    note(detail)
                }
                .multilineTextAlignment(.leading)
                .padding(.vertical, 10)
                .frame(maxWidth: .infinity, minHeight: 60, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(label)
            .accessibilityValue(detail)
            button()
        }
        .padding(.horizontal, 16)
        .rowLine()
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
