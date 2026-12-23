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
        if model.signedOut { DiarySignIn(model: model) } else { form }
    }

    private var form: some View {
        Page {
            VStack(alignment: .leading, spacing: 20) {
                SheetHeader(title: draft.editing ? "Kaydı düzelt" : "Kayıt ekle", closeLabel: "Vazgeç") { model.closeDraft() }
                VStack(alignment: .leading, spacing: 20) {
                    if !model.personal {
                        Notice { WarningText("Örnek kip: giriş koruması yok. Gerçek sağlık verisi girmeyin.") }
                    }
                    if !draft.editing {
                        Segments(label: "Eklenecek kayıt", options: EntryType.allCases.map { ($0, $0.label) }, selection: binding(\.type))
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

    @ViewBuilder
    private var fields: some View {
        switch draft.type {
        case .meal:
            amount("Karbonhidrat", "gram", binding(\.carbs), Palette.meal, "Bilmiyorsanız boş bırakın. Sıfır değil, \"bilinmiyor\" yazılır.")
            InputField(label: "Ne yendi?", focused: focus == .name) {
                TextField("Ne yendi?", text: Binding { draft.mealName } set: { binding(\.mealName).wrappedValue = String($0.prefix(100)) },
                          prompt: Text(verbatim: ""))
                    .accessibilityLabel("Ne yendi?")
                    .submitLabel(.done)
                    .focused($focus, equals: .name)
            }
        case .fingerstick:
            amount("Parmak ucu şekeri", "mg/dL", binding(\.glucose), Palette.glucose, "Ölçüm cihazında gördüğünüz değeri yazın.", whole: true)
        case .insulin:
            amount("Verilen doz", "ünite", binding(\.units), Palette.insulin,
                   "Yalnız kalem veya enjektörle verilmiş hızlı etkili dozu yazın. Pompanın verdiği dozu yazmayın. Uzun etkili (bazal) insülin bu sürümde girilemez.")
        }
    }

    private func amount(_ label: String, _ unit: String, _ text: Binding<String>, _ color: Color, _ hint: String,
                        whole: Bool = false) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(label).type(TypeStyle(size: 15, weight: .semibold)).accessibilityHidden(true)
            HStack(alignment: .firstTextBaseline, spacing: 10) {
                TextField(label, text: text, prompt: Text(verbatim: ""))
                    .type(TypeStyle(size: 64, weight: .semibold, maxScale: 1.2))
                    .keyboardType(whole ? .numberPad : .decimalPad)
                    .focused($focus, equals: .amount)
                    .accessibilityLabel("\(label) (\(unit))")
                    .accessibilityHint(hint)
                Text(unit).type(TypeStyle(size: 18, maxScale: 1.6)).foregroundStyle(Palette.textMuted).accessibilityHidden(true)
            }
            .overlay(alignment: .bottom) { Rectangle().fill(color).frame(height: 3) }
            Text(hint).type(.secondary).foregroundStyle(Palette.textMuted).padding(.top, 6).accessibilityHidden(true)
        }
        .card()
    }

    // MARK: Tarih ve saat

    private static let turkey: Calendar = {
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
                DatePicker("Saat", selection: Binding { at(time) } set: { binding(\.time).wrappedValue = turkeyTime($0) },
                           displayedComponents: .hourAndMinute)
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

private extension View {
    func pickerRow() -> some View {
        self.type(.bodyStrong)
            .padding(.vertical, 8)
            .padding(.horizontal, 16)
            .frame(minHeight: 56)
            .rowLine()
    }
}
