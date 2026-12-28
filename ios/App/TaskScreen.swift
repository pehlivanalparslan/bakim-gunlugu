import BakimCore
import SwiftUI

/// Başka bir bölümü açan satır.
struct LinkCard: View {
    let title: String
    let note: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 1) {
                    Text(title).type(.bodyStrong)
                    Text(note).type(.secondary).foregroundStyle(Palette.textMuted)
                }
                .multilineTextAlignment(.leading)
                .frame(maxWidth: .infinity, alignment: .leading)
                Image(systemName: "chevron.right").font(.system(size: 13, weight: .semibold)).foregroundStyle(Palette.textMuted)
                    .accessibilityHidden(true)
            }
            .card()
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

/// Bakım sekmesindeki giriş kartı; açık görev sayısı sekmeye bakınca görülür.
struct TasksCard: View {
    let model: TaskModel

    var body: some View { LinkCard(title: tr("Kim ilgileniyor?"), note: note) { model.open() } }

    private var note: String {
        if model.failure != nil { return tr("Görevler alınamadı") }
        guard let open = model.view?.tasks.filter({ !$0.isClosed }).count else { return tr("Bakım görevleri ve devri") }
        return open == 0 ? tr("Açık görev yok") : tr("{0} açık görev", open)
    }
}

/// Durum renkle birlikte işaretle gösterilir, ekran okuyucuya sözle söylenir.
struct StateMark: View {
    let state: String
    let title: String
    var text: String?

    private var symbol: (name: String, color: Color, spoken: String) {
        switch state {
        case "done": ("checkmark.circle.fill", Palette.accent, tr("Tamam"))
        case "review": ("exclamationmark.circle", Palette.noticeText, tr("İnceleme gerekir"))
        case "off": ("minus.circle", Palette.textMuted, tr("Yok"))
        default: ("circle", Palette.textMuted, tr("Bekliyor"))
        }
    }

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 10) {
            Image(systemName: symbol.name).font(.system(size: 20)).foregroundStyle(symbol.color).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 1) {
                Text(title).type(.bodyStrong)
                if let text { Text(text).type(.secondary).foregroundStyle(Palette.textMuted) }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .accessibilityElement(children: .combine)
        .accessibilityValue(symbol.spoken)
    }
}

/// Bakım devri: kim okudu, kim üstlendi, ne bildirildi ve cihaz neyi teyit etti.
struct TaskSheet: View {
    let model: TaskModel
    @FocusState private var focus: String?

    var body: some View {
        ZStack {
            if model.day.signedOut {
                DiarySignIn(model: model.day, unsaved: model.form != nil) { model.leave() }
            } else if let form = model.form {
                page(form)
            } else {
                list
            }
        }
        // Yazılanlar yanlışlıkla aşağı kaydırınca kaybolmasın.
        .interactiveDismissDisabled(model.form != nil || model.busy)
        .onChange(of: model.notice) { announce(model.notice) }
        .onChange(of: model.message) { announce(model.message) }
    }

    private func announce(_ text: String?) {
        if let text { AccessibilityNotification.Announcement(text).post() }
    }

    // MARK: Liste

    private var list: some View {
        Page {
            VStack(alignment: .leading, spacing: 12) {
                SheetHeader(title: tr("Kim ilgileniyor?"), closeLabel: tr("Kapat")) { model.leave() }
                VStack(alignment: .leading, spacing: 12) {
                    if !model.day.personal { hint(tr("Örnek kip. Gerçek sağlık verisi girmeyin.")) }
                    if let failure = model.failure {
                        Notice {
                            WarningText(tr("Görevler alınamadı.{0} {1}", model.view.map { tr(" Aşağıdakiler {0} durumudur; başkası bu arada üstlenmiş olabilir.", formatDateTime($0.now)) } ?? "", failure))
                        }
                        Button(tr("Yeniden dene")) { Task { await model.load() } }.buttonStyle(SecondaryButtonStyle())
                    }
                    if let notice = model.notice { Notice { Text(notice) } }
                    if let view = model.view {
                        tasks(view)
                    } else if model.failure == nil {
                        ProgressView(tr("Yükleniyor…")).frame(maxWidth: .infinity).padding(.top, 60)
                    }
                }
                .padding(.horizontal, 12)
            }
        }
    }

    @ViewBuilder
    private func tasks(_ view: TasksView) -> some View {
        let open = view.tasks.filter { !$0.isClosed }, closed = view.tasks.filter(\.isClosed)
        if model.day.plans.has(.tasks) { Button(tr("Görev ekle")) { model.add() }.buttonStyle(PrimaryButtonStyle()) }
        else { LockedFeature(feature: .tasks, plans: model.day.plans).card() }
        if open.isEmpty { hint(tr("Açık görev yok.")) }
        ForEach(open) { TaskCard(model: model, task: $0) }
        if !closed.isEmpty {
            Text(tr("Son 7 günde kapananlar")).sectionTitle().padding(.horizontal, 8).padding(.top, 12)
            ForEach(closed) { TaskCard(model: model, task: $0) }
        }
        hint(tr("Bu ekran telefona bildirim göndermez; yeni görevi görmek için ekranı açmak gerekir. Acil durumda telefonla arayın."))
    }

    // MARK: Formlar

    private func page(_ form: TaskForm) -> some View {
        Page {
            VStack(alignment: .leading, spacing: 20) {
                SheetHeader(title: title(form), closeLabel: tr("Vazgeç")) { model.close() }
                VStack(alignment: .leading, spacing: 20) {
                    switch form {
                    case .new(let draft): new(draft)
                    case .report(let draft): report(draft)
                    case .cancel(let draft): cancel(draft)
                    }
                }
                .padding(.horizontal, 20)
            }
        }
        .scrollDismissesKeyboard(.interactively)
        .safeAreaInset(edge: .bottom, spacing: 0) {
            SubmitBar(title: model.busy ? tr("Gönderiliyor…") : submitTitle(form), message: model.message, enabled: true) {
                focus = nil
                Task { await model.save() }
            }
        }
        .disabled(model.busy)
    }

    private func title(_ form: TaskForm) -> String {
        switch form {
        case .new: tr("Görev ekle")
        case .report(let draft): draft.task.correcting ? tr("Bildirimi düzelt") : tr("Sonucu bildir")
        case .cancel: tr("Görevi iptal et")
        }
    }

    private func submitTitle(_ form: TaskForm) -> String {
        switch form {
        case .new: tr("Kaydet")
        case .report: tr("Bildir")
        case .cancel: tr("İptal et")
        }
    }

    private func hint(_ text: String) -> some View { Text(text).type(.secondary).foregroundStyle(Palette.textMuted).padding(.horizontal, 8) }

    private func field(_ label: String, _ text: Binding<String>, _ keyboard: UIKeyboardType = .default, limit: Int = 300) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            InputField(label: label, focused: focus == label) {
                TextField(label, text: Binding { text.wrappedValue } set: { text.wrappedValue = String($0.prefix(limit)) }, prompt: Text(verbatim: ""))
                    .accessibilityLabel(label)
                    .keyboardType(keyboard)
                    .submitLabel(.done)
                    .focused($focus, equals: label)
            }
            if limit == 300, keyboard == .default { DictateNote(text: text, limit: limit) }
        }
    }

    @ViewBuilder
    private func new(_ draft: TaskDraft) -> some View {
        if !model.day.personal { Notice { WarningText(tr("Örnek kip: giriş koruması yok. Gerçek sağlık verisi girmeyin.")) } }
        Segments(label: tr("Görevin türü"), options: TaskKind.main.map { ($0, $0.title) },
                 selection: Binding { draft.kind.isInsulin ? .insulin : draft.kind } set: { bind(draft, \.kind).wrappedValue = $0 })
        if draft.kind.isInsulin {
            InsulinSegments(longActing: Binding { draft.kind == .longInsulin } set: { bind(draft, \.kind).wrappedValue = $0 ? .longInsulin : .insulin })
        }
        field(tr("Ne yapılacak?"), bind(draft, \.title), limit: 80)
        if draft.kind.isInsulin {
            field(tr("Miktar (ünite)"), bind(draft, \.units), .decimalPad)
            hint(tr("Yazdığınız miktar aynen gösterilir; uygulama hesaplamaz. Bilmiyorsanız boş bırakın."))
        }
        VStack(spacing: 0) {
            Toggle(tr("Saat belirt"), isOn: Binding { draft.time != nil } set: { bind(draft, \.time).wrappedValue = $0 ? turkeyTime(model.now) : nil }).pickerRow()
            if let time = draft.time {
                TurkishMoment(date: bind(draft, \.date), time: Binding { time } set: { bind(draft, \.time).wrappedValue = $0 })
            }
        }
        .rowCard()
        field(tr("Not (isteğe bağlı)"), bind(draft, \.note))
        if let people = model.view?.people {
            VStack(alignment: .leading, spacing: 0) {
                Text(tr("Kim görecek?")).sectionTitle().padding(16)
                ForEach(people, id: \.id) { person in
                    // Günlük sahibi her görevi görür.
                    let owner = person.id == "owner"
                    Toggle(person.name, isOn: Binding { owner || draft.audience.contains(person.id) } set: { on in
                        bind(draft, \.audience).wrappedValue = on ? draft.audience + [person.id] : draft.audience.filter { $0 != person.id }
                    })
                    .disabled(owner)
                    .pickerRow()
                }
            }
            .rowCard()
            hint(tr("Görevi, notu ve yapılan işlemleri görecekler: {0}. Görevi siz de görürsünüz.", people.filter { $0.id == "owner" || draft.audience.contains($0.id) }.map(\.name).joined(separator: ", ")))
        }
    }

    private func bind<Value>(_ draft: TaskDraft, _ path: WritableKeyPath<TaskDraft, Value> & Sendable) -> Binding<Value> {
        Binding { draft[keyPath: path] } set: { value in
            guard case .new(var next) = model.form else { return }
            next[keyPath: path] = value
            model.change(.new(next))
        }
    }

    @ViewBuilder
    private func report(_ draft: ReportDraft) -> some View {
        let task = draft.task, insulin = TaskKind(rawValue: task.kind)?.isInsulin == true
        Text(task.title + (task.plannedUnits.map { tr(" · yazılan miktar {0}", formatUnits($0)) } ?? "")).type(.bodyStrong)
        Segments(label: tr("Sonuç"), options: Outcome.allCases.map { (Optional($0), $0.title) }, selection: bind(draft, \.outcome))
        if let outcome = draft.outcome, outcome != .notDone {
            if insulin {
                field(tr("Gerçekte verilen miktar (ünite)"), bind(draft, \.units), .decimalPad)
                hint(tr("Bilmiyorsanız boş bırakın; sıfır değil “bilinmiyor” sayılır."))
            }
            TurkishMoment(date: bind(draft, \.date), time: bind(draft, \.time), until: model.now).rowCard()
        }
        if task.correcting { field(tr("Neden düzeltiyorsunuz?"), bind(draft, \.reason)) }
        field(tr("Not (isteğe bağlı)"), bind(draft, \.note))
        hint(tr("Görecekler: {0}.{1}{2}", task.audience.joined(separator: ", "), (insulin ? tr(" Bildirim insülin toplamını değiştirmez; toplama yalnız cihaz kaydı veya günlüğe eklenen doz girer.") : ""), (task.correcting ? tr(" İlk bildirim geçmişte kalır.") : "")))
    }

    private func bind<Value>(_ draft: ReportDraft, _ path: WritableKeyPath<ReportDraft, Value> & Sendable) -> Binding<Value> {
        Binding { draft[keyPath: path] } set: { value in
            guard case .report(var next) = model.form else { return }
            next[keyPath: path] = value
            model.change(.report(next))
        }
    }

    @ViewBuilder
    private func cancel(_ draft: CancelDraft) -> some View {
        Text(draft.task.title).type(.bodyStrong)
        if draft.task.taken { Text(tr("{0}; iptal ettiğinizi ayrıca haber verin.", draft.task.statusText)).type(.body) }
        Text(tr("Uygulanmış olabilirse sonucu yine de bildirilebilir.")).type(.body)
        field(tr("Neden (isteğe bağlı)"), Binding { draft.reason } set: {
            var next = draft
            next.reason = $0
            model.change(.cancel(next))
        })
    }
}

/// Türkiye saatiyle tarih ve saat satırları.
struct TurkishMoment: View {
    @Binding var date: String
    @Binding var time: String
    /// Varsa daha sonrası seçilemez.
    var until: Date?

    var body: some View {
        VStack(spacing: 0) {
            let day = Binding { BakimCore.date("\(date)T12:00:00+03:00") } set: { date = turkeyDay($0) }
            Group {
                if let until {
                    DatePicker(tr("Tarih"), selection: day, in: ...BakimCore.date("\(turkeyDay(until))T23:59:59+03:00"), displayedComponents: .date)
                } else {
                    DatePicker(tr("Tarih"), selection: day, displayedComponents: .date)
                }
            }
            .pickerRow()
            DatePicker(tr("Saat"), selection: Binding { BakimCore.date("\(date)T\(time):00+03:00") } set: { time = turkeyTime($0) },
                       displayedComponents: .hourAndMinute)
                .pickerRow()
        }
        .environment(\.calendar, EntryForm.turkey)
        .environment(\.timeZone, EntryForm.turkey.timeZone)
        .environment(\.locale, Language.locale)
    }
}

private struct TaskCard: View {
    let model: TaskModel
    let task: CareTask
    @State private var showsHistory = false

    var body: some View {
        let open = model.expanded == task.id
        VStack(alignment: .leading, spacing: 12) {
            Button { Task { await model.expand(task) } } label: {
                HStack(spacing: 12) {
                    VStack(alignment: .leading, spacing: 1) {
                        Text(task.title).type(.bodyStrong)
                        muted([TaskKind(rawValue: task.kind)?.title, task.dueAt.map(formatDateTime)].compactMap { $0 }.joined(separator: " · "))
                        Text(task.statusText).type(.body)
                        if task.late == true {
                            Label(tr("Gecikti"), systemImage: "clock.badge.exclamationmark").type(TypeStyle(size: 14, weight: .semibold))
                                .foregroundStyle(Palette.noticeText)
                                .padding(.horizontal, 8).padding(.vertical, 2)
                                .background(Palette.noticeBackground, in: RoundedRectangle(cornerRadius: Corner.icon, style: .continuous))
                        }
                    }
                    .multilineTextAlignment(.leading)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    Image(systemName: open ? "chevron.up" : "chevron.down").font(.system(size: 13, weight: .semibold))
                        .foregroundStyle(Palette.textMuted).accessibilityHidden(true)
                }
                .frame(minHeight: 44)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityValue(open ? tr("Ayrıntı açık") : tr("Ayrıntı kapalı"))
            if open { details.disabled(model.busy) }
        }
        .card()
    }

    private func muted(_ text: String) -> some View { Text(text).type(.secondary).foregroundStyle(Palette.textMuted) }

    private func act(_ action: TaskAction) { Task { await model.act(task, action) } }

    @ViewBuilder
    private var details: some View {
        let candidates = task.candidates ?? []
        if let units = task.plannedUnits {
            VStack(alignment: .leading, spacing: 1) {
                Text(tr("Yazılan miktar: {0}", formatUnits(units))).type(.bodyStrong)
                muted(tr("{0} yazdı, uygulama hesaplamadı", task.createdBy))
            }
        }
        if let note = task.note { Text(note).type(.body) }
        ForEach(task.stages, id: \.code) { StateMark(state: $0.state, title: $0.name, text: $0.text) }
        if !candidates.isEmpty, task.can("link") {
            Notice {
                VStack(alignment: .leading, spacing: 8) {
                    Text(tr("Yakın saatte doz kaydı var. Bildirilen dozla aynı mı?")).fontWeight(.semibold)
                    ForEach(candidates, id: \.eventId) { dose in
                        Text("\(formatDateTime(dose.at)), \(formatUnits(dose.units)), \(dose.source)\(dose.device ? "" : tr(" (elle girilmiş)"))")
                        Button(tr("Aynı doz, eşleştir")) { act(TaskAction("link", task, eventId: dose.eventId)) }.buttonStyle(SecondaryButtonStyle())
                    }
                }
            }
        }
        if let message = model.message { Notice { WarningText(message) } }
        if task.can("take") {
            Button(task.taken ? tr("Görevi devral") : tr("Ben ilgileniyorum")) { act(TaskAction("take", task, replace: task.taken ? true : nil)) }
                .buttonStyle(PrimaryButtonStyle())
        }
        if task.can("report") {
            let button = Button(task.isClosed || task.status == "review" ? tr("Bildirimi düzelt") : tr("Sonucu bildir")) { model.report(task) }
            if task.can("take") { button.buttonStyle(SecondaryButtonStyle()) } else { button.buttonStyle(PrimaryButtonStyle()) }
        }
        Group {
            if task.can("record") {
                Button(candidates.isEmpty ? tr("Dozu günlüğe ekle") : tr("Ayrı doz, günlüğe ekle")) {
                    act(TaskAction("record", task, separate: candidates.isEmpty ? nil : true))
                }
            }
            if task.can("unlink") { Button(tr("Eşleştirmeyi kaldır")) { act(TaskAction("unlink", task)) } }
            if task.can("release") { Button(tr("Görevi bırak")) { act(TaskAction("release", task)) } }
            if task.can("cancel") { Button(tr("Görevi iptal et")) { model.cancel(task) } }
            Button(showsHistory ? tr("Geçmişi gizle") : tr("Geçmişi göster")) { showsHistory.toggle() }
        }
        .buttonStyle(SecondaryButtonStyle())
        muted(tr("Görebilenler: {0}", task.audience.joined(separator: ", ")))
        if showsHistory {
            ForEach(Array((task.history ?? []).enumerated()), id: \.offset) { _, line in
                muted("\(formatDateTime(line.at)): \(line.person) \(line.text)")
            }
        }
    }
}
