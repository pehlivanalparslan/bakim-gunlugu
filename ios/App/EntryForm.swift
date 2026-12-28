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
                SheetHeader(title: draft.editing ? tr("Kaydı düzelt") : tr("Kayıt ekle"), closeLabel: tr("Vazgeç")) { model.closeDraft() }
                VStack(alignment: .leading, spacing: 20) {
                    if !model.personal {
                        Notice { WarningText(tr("Örnek kip: giriş koruması yok. Gerçek sağlık verisi girmeyin.")) }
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
                        Segments(label: tr("Eklenecek kayıt"), options: model.entryTypes.map { ($0, $0.label) }, selection: binding(\.type))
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
            SubmitBar(title: model.busy ? tr("Gönderiliyor…") : model.person.map { tr("{0} için kaydet", $0) } ?? tr("Kaydet"), message: model.message, enabled: true) {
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
            amount(tr("Karbonhidrat"), tr("gram"), carbs, Palette.meal, tr("Bilmiyorsanız boş bırakın. Sıfır değil, \"bilinmiyor\" yazılır."))
            if let estimate = draft.estimate {
                Notice {
                    VStack(alignment: .leading, spacing: 4) {
                        if draft.testEstimate { Text(tr("Test verisi, gerçek öğün değil.")).fontWeight(.semibold) }
                        Text(tr("Tahmin yazıldı: {0} g arası olabilir. Kaydetmeden önce kontrol edip düzeltin.", estimate.range))
                    }
                }
            }
            Button(draft.picks.isEmpty ? tr("Yiyecek seç, karbonhidratı hesapla") : tr("Seçilen yiyecekleri düzelt")) {
                focus = nil
                Task { await model.openMeal() }
            }
            .buttonStyle(SecondaryButtonStyle())
            InputField(label: tr("Ne yendi?"), focused: focus == .name) {
                TextField(tr("Ne yendi?"), text: Binding { draft.mealName } set: { binding(\.mealName).wrappedValue = String($0.prefix(100)) },
                          prompt: Text(verbatim: ""))
                    .accessibilityLabel(tr("Ne yendi?"))
                    .submitLabel(.done)
                    .focused($focus, equals: .name)
            }
            if !draft.editing { suggestions }
        case .fingerstick:
            amount(tr("Parmak ucu şekeri"), "mg/dL", binding(\.glucose), Palette.glucose, tr("Ölçüm cihazında gördüğünüz değeri yazın."), whole: true)
        case .insulin:
            InsulinSegments(longActing: binding(\.isLongActing))
            amount(tr("Verilen doz"), tr("ünite"), binding(\.units), draft.isLongActing ? Palette.insulinBasal : Palette.insulin,
                   draft.isLongActing ? tr("Günde bir veya iki kez yapılan bazal insülin. Günün toplamına girer; doz hesabında etkisi süren insülin sayılmaz.")
                       : tr("Öğün veya düzeltme için kalemle ya da enjektörle verilen doz. Pompanın verdiği dozu yazmayın."))
        }
    }

    private static var mealTimes: [String] { [tr("Kahvaltı"), tr("Öğle yemeği"), tr("Akşam yemeği"), tr("Ara öğün")] }

    @ViewBuilder
    private var suggestions: some View {
        Chips(options: Self.mealTimes, chosen: Self.mealTimes.firstIndex(of: draft.mealName)) { binding(\.mealName).wrappedValue = Self.mealTimes[$0] }
        if !model.frequent.isEmpty {
            VStack(alignment: .leading, spacing: 10) {
                Text(tr("Sık yenenler")).type(.bodyStrong).accessibilityAddTraits(.isHeader)
                Text(tr("Dokununca adı ve en son yazdığınız karbonhidrat dolar. Bugünkü miktar farklıysa düzeltin."))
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
        calendar.locale = Language.locale
        calendar.timeZone = TimeZone(secondsFromGMT: 3 * 3600)!
        return calendar
    }()

    private func at(_ time: String) -> Date { date("\(draft.date)T\(time):00+03:00") }

    private var moment: some View {
        VStack(spacing: 0) {
            DatePicker(tr("Tarih"), selection: Binding { at("12:00") } set: { binding(\.date).wrappedValue = turkeyDay($0) },
                       in: ...date("\(turkeyDay(model.now))T23:59:59+03:00"), displayedComponents: .date)
                .pickerRow()
            if let time = draft.time {
                HStack(spacing: 8) {
                    DatePicker(tr("Saat"), selection: Binding { at(time) } set: { binding(\.time).wrappedValue = turkeyTime($0) },
                               displayedComponents: .hourAndMinute)
                    MinuteButtons(day: draft.date, time: time, now: model.now) {
                        var next = draft
                        (next.date, next.time) = ($0, $1)
                        model.change(next)
                    }
                }
                .pickerRow()
            } else if let picked = pickedTime {
                DatePicker(tr("Saat"), selection: Binding { picked } set: { pickedTime = $0 }, displayedComponents: .hourAndMinute)
                    .datePickerStyle(.wheel)
                    .labelsHidden()
                    .frame(maxWidth: .infinity)
                    .rowLine()
                Button(tr("Bu saati kullan")) { binding(\.time).wrappedValue = turkeyTime(picked) }
                    .buttonStyle(SecondaryButtonStyle())
                    .padding(16)
            } else {
                // Geçmiş günün saati tahmin edilmez.
                Button { pickedTime = at("12:00") } label: {
                    HStack {
                        Text(tr("Saat"))
                        Spacer()
                        Text(tr("Seçin")).foregroundStyle(Palette.accent)
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(tr("Saat seçin"))
                .pickerRow()
            }
        }
        .rowCard()
        .environment(\.calendar, Self.turkey)
        .environment(\.timeZone, Self.turkey.timeZone)
        .environment(\.locale, Language.locale)
    }

    private var deleteButton: some View {
        Button(tr("Kaydı sil")) { asking = true }
            .buttonStyle(SecondaryButtonStyle())
            .confirmationDialog(tr("Kayıt silinsin mi?"), isPresented: $asking, titleVisibility: .visible) {
                Button(tr("Evet, sil"), role: .destructive) { Task { if await model.delete() { done() } } }
                Button(tr("Hayır, kalsın"), role: .cancel) {}
            } message: {
                Text(tr("Bu kayıt kalıcı olarak silinir ve geri alınamaz."))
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
        button("−5", tr("5 dakika geri"), -5)
        button("+5", tr("5 dakika ileri"), 5)
    }

    private func button(_ title: String, _ label: String, _ minutes: Int) -> some View {
        let next = shiftTime(day, time, minutes: minutes, now: now)
        return Button { if let next { change(next.day, next.time) } } label: {
            Text(title)
                .type(TypeStyle(size: 16, weight: .semibold, maxScale: 1.4))
                .foregroundStyle(next == nil ? Palette.textMuted : Palette.text)
                .fixedSize()
                .frame(minWidth: 44, minHeight: 44)
                .background(Palette.background, in: RoundedRectangle(cornerRadius: Corner.icon, style: .continuous))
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
                        .background(on ? Palette.text : Palette.surface, in: RoundedRectangle(cornerRadius: Corner.control, style: .continuous))
                        .outlined(Corner.control)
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
