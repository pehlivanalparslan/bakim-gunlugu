import BakimCore
import SwiftUI

/// Yeni kayıt ekleme veya kullanıcının kendi girdiği kaydı düzeltme ve silme.
struct EntryForm: View {
    let model: DayModel
    /// Ekran kapanırken modeldeki taslak silinmiştir; son hali görünür kalsın.
    let opened: EntryDraft
    /// Kaydedilince veya silinince çağrılır.
    let done: () -> Void
    @State private var asking = false
    /// Saat seçilirken nil değildir.
    @State private var pickedTime: Date?
    @FocusState private var focus: Field?

    private enum Field { case amount, name }

    private var draft: EntryDraft { model.draft ?? opened }

    var body: some View {
        if model.signedOut {
            DiarySignIn(model: model)
        } else if let meal = model.meal {
            MealScreen(model: model, meal: meal)
        } else {
            form
        }
    }

    private var form: some View {
        Page {
            VStack(alignment: .leading, spacing: 20) {
                SheetHeader(title: draft.editing ? "Kaydı düzelt" : "Kayıt ekle", closeLabel: "Vazgeç") { model.closeDraft() }
                VStack(alignment: .leading, spacing: 20) {
                    if !model.personal {
                        Notice { WarningText("Örnek kip: giriş koruması yok. Gerçek sağlık verisi girmeyin.") }
                    }
                    if let heard = model.heard {
                        Notice {
                            VStack(alignment: .leading, spacing: 6) {
                                Text(tr("Söylenen: \"{0}\"", heard.text))
                                Text(heard.read).fontWeight(.semibold)
                            }
                        }
                        .accessibilityElement(children: .combine)
                    }
                    if !draft.editing {
                        Dictate(label: tr("Sesle doldur")) {
                            focus = nil
                            model.dictate($0)
                            if let read = model.heard?.read { Talk.shared.say(read) }
                        }
                        Segments(label: "Eklenecek kayıt", options: model.entryTypes.map { ($0, $0.label) }, selection: binding(\.type))
                    }
                    fields
                    moment
                    if draft.editing { deleteButton }
                }
                .padding(.horizontal, 20)
            }
        }
        .scrollDismissesKeyboard(.interactively)
        .safeAreaInset(edge: .bottom, spacing: 0) {
            SubmitBar(title: model.busy ? "Gönderiliyor…" : "Kaydet", message: model.message, enabled: true) {
                focus = nil
                Task { if await model.save() { done() } }
            }
        }
        .disabled(model.busy)
        // Yazılanlar yanlışlıkla aşağı kaydırınca kaybolmasın.
        .interactiveDismissDisabled()
    }

    private func binding<Value>(_ path: WritableKeyPath<EntryDraft, Value> & Sendable) -> Binding<Value> {
        Binding { draft[keyPath: path] } set: {
            var next = draft
            next[keyPath: path] = $0
            model.change(next)
        }
    }

    private var carbs: Binding<String> {
        Binding { draft.carbs } set: {
            var next = draft
            next.write(carbs: $0)
            model.change(next)
        }
    }

    @ViewBuilder
    private var fields: some View {
        switch draft.type {
        case .meal:
            amount("Karbonhidrat", "gram", carbs, Palette.meal, "Bilmiyorsanız boş bırakın. Sıfır değil, \"bilinmiyor\" yazılır.")
            if let estimate = draft.estimate {
                Notice {
                    VStack(alignment: .leading, spacing: 4) {
                        if draft.testEstimate { Text("Test verisi, gerçek öğün değil.").fontWeight(.semibold) }
                        Text("Tahmin yazıldı: \(estimate.range) g arası olabilir. Kaydetmeden önce kontrol edip düzeltin.")
                    }
                }
            }
            Button("Karbonhidratı tahmin et") {
                focus = nil
                Task { await model.openMeal() }
            }
            .buttonStyle(SecondaryButtonStyle())
            InputField(label: "Ne yendi?", focused: focus == .name) {
                TextField("Ne yendi?", text: Binding { draft.mealName } set: { binding(\.mealName).wrappedValue = String($0.prefix(100)) },
                          prompt: Text(verbatim: ""))
                    .accessibilityLabel("Ne yendi?")
                    .submitLabel(.done)
                    .focused($focus, equals: .name)
            }
            if !draft.editing { suggestions }
        case .fingerstick:
            amount("Parmak ucu şekeri", "mg/dL", binding(\.glucose), Palette.glucose, "Ölçüm cihazında gördüğünüz değeri yazın.", whole: true)
        case .insulin:
            InsulinSegments(longActing: binding(\.isLongActing))
            amount("Verilen doz", "ünite", binding(\.units), draft.isLongActing ? Palette.insulinBasal : Palette.insulin,
                   draft.isLongActing ? "Günde bir veya iki kez yapılan bazal insülin. Günün toplamına girer; doz hesabında etkisi süren insülin sayılmaz."
                       : "Öğün veya düzeltme için kalemle ya da enjektörle verilen doz. Pompanın verdiği dozu yazmayın.")
        }
    }

    private static let mealTimes = ["Kahvaltı", "Öğle yemeği", "Akşam yemeği", "Ara öğün"]

    @ViewBuilder
    private var suggestions: some View {
        Chips(options: Self.mealTimes, chosen: Self.mealTimes.firstIndex(of: draft.mealName)) { binding(\.mealName).wrappedValue = Self.mealTimes[$0] }
        if !model.frequent.isEmpty {
            VStack(alignment: .leading, spacing: 10) {
                Text("Sık yenenler").type(.bodyStrong).accessibilityAddTraits(.isHeader)
                Text("Dokununca adı ve en son yazdığınız karbonhidrat dolar. Bugünkü miktar farklıysa düzeltin.")
                    .type(.secondary).foregroundStyle(Palette.textMuted)
                Chips(options: model.frequent.map(\.label), chosen: model.frequent.firstIndex { $0.name == draft.mealName }) {
                    var next = draft
                    next.fill(model.frequent[$0])
                    model.change(next)
                }
            }
        }
    }

    private func amount(_ label: String, _ unit: String, _ text: Binding<String>, _ color: Color, _ hint: String,
                        whole: Bool = false) -> some View {
        AmountField(label: label, unit: unit, text: text, color: color, hint: hint, whole: whole, focus: $focus, field: .amount)
    }

    // MARK: Tarih ve saat

    static let turkey: Calendar = {
        var calendar = Calendar(identifier: .gregorian)
        calendar.locale = Locale(identifier: "tr_TR")
        calendar.timeZone = TimeZone(secondsFromGMT: 3 * 3600)!
        return calendar
    }()

    private func at(_ time: String) -> Date { date("\(draft.date)T\(time):00+03:00") }

    private var moment: some View {
        VStack(spacing: 0) {
            DatePicker("Tarih", selection: Binding { at("12:00") } set: { binding(\.date).wrappedValue = turkeyDay($0) },
                       in: ...date("\(turkeyDay(model.now))T23:59:59+03:00"), displayedComponents: .date)
                .pickerRow()
            if let time = draft.time {
                HStack(spacing: 8) {
                    DatePicker("Saat", selection: Binding { at(time) } set: { binding(\.time).wrappedValue = turkeyTime($0) },
                               displayedComponents: .hourAndMinute)
                    MinuteButtons(day: draft.date, time: time, now: model.now) {
                        var next = draft
                        (next.date, next.time) = ($0, $1)
                        model.change(next)
                    }
                }
                .pickerRow()
            } else if let picked = pickedTime {
                DatePicker("Saat", selection: Binding { picked } set: { pickedTime = $0 }, displayedComponents: .hourAndMinute)
                    .datePickerStyle(.wheel)
                    .labelsHidden()
                    .frame(maxWidth: .infinity)
                    .rowLine()
                Button("Bu saati kullan") { binding(\.time).wrappedValue = turkeyTime(picked) }
                    .buttonStyle(SecondaryButtonStyle())
                    .padding(16)
            } else {
                // Geçmiş günün saati tahmin edilmez.
                Button { pickedTime = at("12:00") } label: {
                    HStack {
                        Text("Saat")
                        Spacer()
                        Text("Seçin").foregroundStyle(Palette.accent)
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Saat seçin")
                .pickerRow()
            }
        }
        .rowCard()
        .environment(\.calendar, Self.turkey)
        .environment(\.timeZone, Self.turkey.timeZone)
        .environment(\.locale, Locale(identifier: "tr_TR"))
    }

    private var deleteButton: some View {
        Button("Kaydı sil") { asking = true }
            .buttonStyle(SecondaryButtonStyle())
            .confirmationDialog("Kayıt silinsin mi?", isPresented: $asking, titleVisibility: .visible) {
                Button("Evet, sil", role: .destructive) { Task { if await model.delete() { done() } } }
                Button("Hayır, kalsın", role: .cancel) {}
            } message: {
                Text("Bu kayıt kalıcı olarak silinir ve geri alınamaz.")
            }
    }
}

/// Saati beşer dakika kaydırır; gelecek seçilemez.
struct MinuteButtons: View {
    let day: String
    let time: String
    let now: Date
    let change: (String, String) -> Void

    var body: some View {
        button("−5", "5 dakika geri", -5)
        button("+5", "5 dakika ileri", 5)
    }

    private func button(_ title: String, _ label: String, _ minutes: Int) -> some View {
        let next = shiftTime(day, time, minutes: minutes, now: now)
        return Button { if let next { change(next.day, next.time) } } label: {
            Text(title)
                .type(TypeStyle(size: 16, weight: .semibold, maxScale: 1.4))
                .foregroundStyle(next == nil ? Palette.textMuted : Palette.text)
                .fixedSize()
                .frame(minWidth: 44, minHeight: 44)
                .background(Palette.background, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(next == nil)
        .accessibilityLabel(label)
    }
}

/// Alanı tek dokunuşla dolduran öneriler.
struct Chips: View {
    let options: [String]
    let chosen: Int?
    let pick: (Int) -> Void

    var body: some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 140), spacing: 8)], spacing: 8) {
            ForEach(options.indices, id: \.self) { index in
                let on = index == chosen
                Button { pick(index) } label: {
                    Text(options[index])
                        .type(TypeStyle(size: 15, weight: .semibold))
                        .multilineTextAlignment(.center)
                        .foregroundStyle(on ? Palette.background : Palette.text)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                        .frame(maxWidth: .infinity)
                        .tall(48)
                        .background(on ? Palette.text : Palette.surface, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                        .outlined(14)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(on ? .isSelected : [])
            }
        }
    }
}

extension View {
    func pickerRow() -> some View {
        self.type(.bodyStrong)
            .padding(.vertical, 8)
            .padding(.horizontal, 16)
            .frame(minHeight: 56)
            .rowLine()
    }
}
