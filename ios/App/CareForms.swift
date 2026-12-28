import BakimCore
import SwiftUI

/// Bakım kaydı, acil durum kartı ve egzersiz öncesi kontrol formları.
struct CareFormSheet: View {
    let model: CareModel
    /// Ekran kapanırken modeldeki form silinmiştir; son hali görünür kalsın.
    @State private var opened: CareForm?
    @State private var asking = false
    @FocusState private var focus: String?

    var body: some View {
        ZStack {
            if model.day.signedOut { DiarySignIn(model: model.day) { model.close() } } else if let form = model.form ?? opened { page(form) }
        }
        .onChange(of: model.form, initial: true) { if let form = model.form { opened = form } }
        // Yazılanlar yanlışlıkla aşağı kaydırınca kaybolmasın.
        .interactiveDismissDisabled()
    }

    private func page(_ form: CareForm) -> some View {
        Page {
            VStack(alignment: .leading, spacing: 20) {
                SheetHeader(title: title(form), closeLabel: tr("Vazgeç")) { model.close() }
                VStack(alignment: .leading, spacing: 20) {
                    switch form {
                    case .record(let draft): sample; record(draft)
                    case .card(let draft): sample; card(draft)
                    case .check(let draft): check(draft)
                    case .move(let draft): move(draft)
                    }
                }
                .padding(.horizontal, 20)
            }
        }
        .scrollDismissesKeyboard(.interactively)
        .safeAreaInset(edge: .bottom, spacing: 0) {
            SubmitBar(title: submitTitle(form), message: model.message, enabled: true) {
                focus = nil
                Task { await model.save() }
            }
        }
        .disabled(model.busy)
    }

    @ViewBuilder
    private var sample: some View {
        if !model.day.personal { Notice { WarningText(tr("Örnek kip: giriş koruması yok. Gerçek sağlık verisi girmeyin.")) } }
    }

    private func title(_ form: CareForm) -> String {
        switch form {
        case .record(let draft): draft.editing ? tr("Kaydı düzelt") : draft.kind.title
        case .card: tr("Acil durum kartı")
        case .check: tr("Egzersiz öncesi kontrol")
        case .move: tr("Başka yere taşı")
        }
    }

    private func submitTitle(_ form: CareForm) -> String {
        if case .check = form { return model.busy ? tr("Kontrol ediliyor…") : tr("Kontrol et") }
        if model.busy { return tr("Gönderiliyor…") }
        if case .move = form { return tr("Taşı") }
        return tr("Kaydet")
    }

    // MARK: Alanlar

    @ViewBuilder
    private func field(_ label: String, _ text: Binding<String>, _ keyboard: UIKeyboardType = .default, limit: Int = 500, tall: Bool = false) -> some View {
        InputField(label: label, focused: focus == label) {
            TextField(label, text: Binding { text.wrappedValue } set: { text.wrappedValue = String($0.prefix(limit)) }, prompt: Text(verbatim: ""), axis: tall ? .vertical : .horizontal)
                .lineLimit(tall ? 6 : 1)
                .padding(.vertical, tall ? 14 : 0)
                .accessibilityLabel(label)
                .keyboardType(keyboard)
                .submitLabel(.done)
                .focused($focus, equals: label)
        }
        if tall { DictateNote(text: text, limit: limit) }
    }

    private func hint(_ text: String) -> some View { Text(text).type(.secondary).foregroundStyle(Palette.textMuted) }

    /// Tek satırlık seçim; seçenekler dokununca açılır.
    private func choice(_ label: String, _ names: [CareName], none: String? = nil, _ selection: Binding<String?>) -> some View {
        HStack {
            Text(label).accessibilityHidden(true)
            Spacer(minLength: 12)
            Picker(label, selection: selection) {
                if let none { Text(none).tag(String?.none) }
                ForEach(names, id: \.code) { Text($0.title).tag(String?.some($0.code)) }
            }
            .labelsHidden()
        }
        .pickerRow()
        .rowCard()
    }

    // MARK: Kayıt

    @ViewBuilder
    private func record(_ draft: CareDraft) -> some View {
        switch draft.kind {
        case .change:
            choice(tr("Değişen parça"), careItems, Binding { draft.item } set: { item in choose { $0.choose(item: item, $1) } })
            if draft.onBody {
                choice(tr("Takıldığı yer"), careSites, none: tr("Yazılmadı"), bind(draft, \.site))
                if let next = model.view?.nextSite { hint(tr("En uzun süredir dinlenen: {0}", careSites[next])) }
            }
            field(tr("Kaç gün kullanılacak?"), bind(draft, \.days), .numberPad)
            hint(tr("Cihazın kılavuzundaki süreyi yazın; model değişirse süre de değişir."))
            if let supplies = model.view?.supplies, supplies.contains(where: { $0.item == draft.item }) {
                choice(tr("Nereden alındı?"), carePlaces, none: tr("Yazılmadı"), bind(draft, \.place))
                hint(tr("Seçmezseniz önce evdekinden düşer."))
            }
        case .ketone:
            field(tr("Kandaki keton (mmol/L)"), bind(draft, \.ketone), .decimalPad)
            Toggle(tr("Kusma var"), isOn: bind(draft, \.vomiting)).type(.body)
        case .exercise:
            field(tr("Ne yapıldı?"), bind(draft, \.name), limit: 100)
            field(tr("Süre (dakika)"), bind(draft, \.minutes), .numberPad)
        case .checkup:
            choice(tr("Kontrol"), careTests, Binding { draft.test } set: { test in choose { if let test { $0.choose(test: test, $1) } } })
            if draft.test == "hba1c" { field(tr("Sonuç (%)"), bind(draft, \.value), .decimalPad) }
            field(tr("Kaç ayda bir?"), bind(draft, \.months), .numberPad)
        case .supply:
            field(tr("Malzemenin adı"), bind(draft, \.name), limit: 100)
            choice(tr("Hangi parçanın stoğu?"), careItems, none: tr("Diğer"), Binding { draft.item } set: { item in choose { $0.choose(item: item, $1) } })
            hint(draft.item == nil ? tr("Diğer malzemeler elle sayılır.") : tr("Bundan sonra kaydettiğiniz her değişim tek bir kutudan bir adet düşer. Ev, okul ve çantadakini ayrı ayrı ekleyin; aynı kutuyu iki yere yazmayın."))
            choice(tr("Nerede duruyor?"), carePlaces, bind(draft, \.place))
            field(tr("Şu an kaç adet var?"), bind(draft, \.count), .numberPad)
            optionalDay(tr("Son kullanma tarihi"), bind(draft, \.expires))
            if draft.editing { Button(tr("Başka yere taşı")) { model.openMove() }.buttonStyle(SecondaryButtonStyle()) }
        case .sleep:
            hint(tr("Uyuduğunuz günü ve saati, sonra uyandığınız saati yazın. Uyanma saati küçükse ertesi gün sayılır."))
        case .note:
            field(tr("Bugün beni zorlayan neydi?"), bind(draft, \.text), tall: true)
            Toggle(tr("Randevu özetine ekle"), isOn: bind(draft, \.share)).type(.body)
            hint(tr("Seçmezseniz not özete girmez. Uygulama hiçbir yere göndermez."))
        case .question:
            field(tr("Ne sormak istiyorsunuz?"), bind(draft, \.text), tall: true)
            Toggle(tr("Randevu özetine ekle"), isOn: bind(draft, \.share)).type(.body)
            hint(tr("Özete en çok 3 soru girer. Uygulama hiçbir yere göndermez."))
        case .medicine:
            field(tr("İlacın adı"), bind(draft, \.name), limit: 100)
            if let names = model.view?.medicineNames, !names.isEmpty {
                Chips(options: names, chosen: names.firstIndex(of: draft.name)) { bind(draft, \.name).wrappedValue = names[$0] }
            }
            field(tr("Not (isteğe bağlı)"), bind(draft, \.text))
            hint(tr("İnsülini buraya değil İnsülin kaydına yazın; buradaki kayıt doz hesabına katılmaz."))
        case .hypo:
            Notice { WarningText(tr("Şeker şu an düşükse kaydı sonraya bırakın, önce düşüğü düzeltin.")) }
            Toggle(tr("Bilinç kaybı veya nöbet oldu ya da başkasının yardımı gerekti"), isOn: bind(draft, \.severe)).type(.body)
            field(tr("Belirtiler ve yapılanlar (isteğe bağlı)"), bind(draft, \.text), tall: true)
            hint(tr("Ölçtüğünüz değeri ayrıca Şeker kaydı olarak ekleyin."))
        case .trip:
            field(tr("Seyahatin adı"), bind(draft, \.name), limit: 100)
            VStack(spacing: 0) {
                dayPicker(tr("Gidiş"), bind(draft, \.startsOn))
                dayPicker(tr("Dönüş"), bind(draft, \.endsOn))
            }
            .turkishPicker()
            trip(draft).task { await model.loadCountries() }
        }
        if draft.kind != .supply, draft.kind != .trip { moment(draft) }
        if draft.editing { deleteButton }
    }

    @ViewBuilder
    private func destination(_ draft: CareDraft) -> some View {
        let found = draft.country == nil ? (model.countries ?? []).search(draft.countryText) : []
        let zones = model.countries?.first { $0.code == draft.country }?.zones ?? []
        field(tr("Hangi ülkeye?"), bind(draft, \.countryText), limit: 60)
        if !found.isEmpty { Chips(options: found.map(\.name), chosen: nil) { index in choose { next, _ in next.choose(country: found[index]) } } }
        hint(model.countries?.isEmpty == true ? tr("Ülke listesi alınamadı. Seyahati şimdi kaydedip ülkeyi sonra seçebilirsiniz.") : tr("Yazıp listeden seçin. Türkiye içindeyse boş bırakın."))
        if zones.count > 1 {
            Text(tr("Saati hangi yerle aynı?")).type(.bodyStrong)
            Chips(options: zones.map(\.name), chosen: zones.firstIndex { $0.id == draft.zone }) { index in
                bind(draft, \.zone).wrappedValue = zones[index].id == draft.zone ? nil : zones[index].id
            }
        }
    }

    private func trip(_ draft: CareDraft) -> some View {
        VStack(alignment: .leading, spacing: 20) {
            destination(draft)
            Toggle(tr("Uçakla gidiyoruz"), isOn: bind(draft, \.flight)).type(.body)
            field(tr("Günde toplam kaç ünite insülin? (isteğe bağlı)"), bind(draft, \.insulin), .numberPad, limit: 3)
            hint(tr("Yalnız yanınıza kaç kalem alacağınızı saymak içindir; doz önerisi değildir."))
        }
    }

    private func bind<Value>(_ draft: CareDraft, _ path: WritableKeyPath<CareDraft, Value> & Sendable) -> Binding<Value> {
        Binding { draft[keyPath: path] } set: { value in choose { next, _ in next[keyPath: path] = value } }
    }

    private func choose(_ edit: (inout CareDraft, CareView) -> Void) {
        guard case .record(var next) = model.form, let view = model.view else { return }
        edit(&next, view)
        model.change(.record(next))
    }

    private func moment(_ draft: CareDraft) -> some View {
        VStack(spacing: 0) {
            DatePicker(tr("Tarih"), selection: Binding { date("\(draft.date)T12:00:00+03:00") } set: { bind(draft, \.date).wrappedValue = turkeyDay($0) },
                       in: ...date("\(turkeyDay(model.now))T23:59:59+03:00"), displayedComponents: .date)
                .pickerRow()
            HStack(spacing: 8) {
                DatePicker(tr("Saat"), selection: Binding { date("\(draft.date)T\(draft.time):00+03:00") } set: { bind(draft, \.time).wrappedValue = turkeyTime($0) },
                           displayedComponents: .hourAndMinute)
                MinuteButtons(day: draft.date, time: draft.time, now: model.now) { day, time in
                    choose { next, _ in (next.date, next.time) = (day, time) }
                }
            }
            .pickerRow()
            if let until = draft.until {
                DatePicker(tr("Uyanma saati"), selection: Binding { date("\(draft.date)T\(until):00+03:00") } set: { bind(draft, \.until).wrappedValue = turkeyTime($0) },
                           displayedComponents: .hourAndMinute)
                    .pickerRow()
            }
        }
        .turkishPicker()
    }

    /// Yazılması isteğe bağlı gün.
    private func optionalDay(_ label: String, _ day: Binding<String?>) -> some View {
        VStack(spacing: 0) {
            Toggle(label, isOn: Binding { day.wrappedValue != nil } set: { day.wrappedValue = $0 ? turkeyDay(model.now) : nil })
                .pickerRow()
            if day.wrappedValue != nil { dayPicker(label, day) }
        }
        .turkishPicker()
    }

    private func dayPicker(_ label: String, _ day: Binding<String?>) -> some View {
        DatePicker(label, selection: Binding { date("\(day.wrappedValue ?? turkeyDay(model.now))T12:00:00+03:00") } set: { day.wrappedValue = turkeyDay($0) },
                   displayedComponents: .date)
            .pickerRow()
    }

    private var deleteButton: some View {
        Button(tr("Kaydı sil")) { asking = true }
            .buttonStyle(SecondaryButtonStyle())
            .confirmationDialog(tr("Kayıt silinsin mi?"), isPresented: $asking, titleVisibility: .visible) {
                Button(tr("Evet, sil"), role: .destructive) { Task { await model.delete() } }
                Button(tr("Hayır, kalsın"), role: .cancel) {}
            } message: {
                Text(tr("Bu kayıt kalıcı olarak silinir ve geri alınamaz."))
            }
    }

    // MARK: Acil durum kartı

    @ViewBuilder
    private func card(_ draft: CardDraft) -> some View {
        field(tr("Çocuğun adı"), bind(draft, \.name), limit: 100)
        field(tr("Kilo (kg)"), bind(draft, \.weight), .decimalPad)
        hint(tr("Düşük şekerde verilecek şeker miktarı buna göre yazılır. Kilo değişince güncelleyin."))
        field(tr("Üzerindeki cihazlar"), bind(draft, \.devices))
        field(tr("Glukagon nerede, ne kadar?"), bind(draft, \.glucagon))
        field(tr("Malzeme nerede?"), bind(draft, \.supplies))
        ForEach(draft.contacts.indices, id: \.self) { index in
            field(tr("{0}. aranacak kişi", index + 1), contact(draft, index, \.name), limit: 100)
            field(tr("{0}. kişinin telefonu", index + 1), contact(draft, index, \.phone), .phonePad, limit: 25)
            if !draft.contacts[index].name.isEmpty {
                choice(tr("{0}. kişinin görevi", index + 1), contactRoles, none: tr("Yazılmadı"), contact(draft, index, \.role))
            }
        }
        field(tr("Not"), bind(draft, \.notes))
        hint(tr("Kartı okul da görür. Engellilik raporu, sigorta ve aile notları karta kendiliğinden eklenmez; buraya da yazmayın."))
        field(tr("Klinik planını kim onayladı?"), bind(draft, \.approvedBy), limit: 100)
        optionalDay(tr("Planın onay tarihi"), bind(draft, \.approvedOn))
        optionalDay(tr("Planın geçerlilik sonu"), bind(draft, \.validUntil))
    }

    private func bind<Value>(_ draft: CardDraft, _ path: WritableKeyPath<CardDraft, Value> & Sendable) -> Binding<Value> {
        Binding { draft[keyPath: path] } set: { value in edit { $0[keyPath: path] = value } }
    }

    private func contact<Value>(_ draft: CardDraft, _ index: Int, _ path: WritableKeyPath<CareCard.Contact, Value> & Sendable) -> Binding<Value> {
        Binding { draft.contacts[index][keyPath: path] } set: { value in edit { $0.contacts[index][keyPath: path] = value } }
    }

    private func edit(_ change: (inout CardDraft) -> Void) {
        guard case .card(var next) = model.form else { return }
        change(&next)
        model.change(.card(next))
    }

    // MARK: Taşıma

    @ViewBuilder
    private func move(_ draft: MoveDraft) -> some View {
        Text(carePlaces[draft.place] + ": " + tr("{0} adet", draft.left)).type(.body)
        field(tr("Kaç adet?"), Binding { draft.count } set: { value in editMove { $0.count = value } }, .numberPad)
        choice(tr("Nereye?"), carePlaces.filter { $0.code != draft.place }, Binding { draft.to } set: { value in if let value { editMove { $0.to = value } } })
    }

    private func editMove(_ change: (inout MoveDraft) -> Void) {
        guard case .move(var next) = model.form else { return }
        change(&next)
        model.change(.move(next))
    }

    // MARK: Egzersiz öncesi kontrol

    @ViewBuilder
    private func check(_ draft: CheckDraft) -> some View {
        // Yanıt en üstte durur ki klavye ve form onu gizlemesin.
        if let advice = model.advice { AdviceBox(advice: advice) }
        field(tr("Şu anki şeker (mg/dL)"), bind(draft, \.glucose), .numberPad)
        field(tr("Keton (mmol/L), ölçüldüyse"), bind(draft, \.ketone), .decimalPad)
        VStack(spacing: 12) {
            Toggle(tr("Şeker düşüyor (ok aşağı)"), isOn: bind(draft, \.falling))
            Toggle(tr("Pompa otomatik modda"), isOn: bind(draft, \.loop))
            Toggle(tr("Son 24 saatte ağır düşük şeker oldu"), isOn: bind(draft, \.severeLow))
        }
        .type(.body)
    }

    private func bind<Value>(_ draft: CheckDraft, _ path: WritableKeyPath<CheckDraft, Value> & Sendable) -> Binding<Value> {
        Binding { draft[keyPath: path] } set: { value in
            guard case .check(var next) = model.form else { return }
            next[keyPath: path] = value
            model.change(.check(next))
        }
    }
}

extension View {
    func turkishPicker() -> some View {
        rowCard()
            .environment(\.calendar, EntryForm.turkey)
            .environment(\.timeZone, EntryForm.turkey.timeZone)
            .environment(\.locale, Language.locale)
    }
}
