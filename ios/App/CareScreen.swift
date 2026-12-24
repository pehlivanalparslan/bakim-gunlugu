import BakimCore
import SwiftUI

/// Cihaz değişimi, malzeme, hastalık günü, egzersiz, kontroller ve acil durum kartı.
struct CareScreen: View {
    let model: CareModel
    let tasks: TaskModel
    let health: HealthModel
    let news: NewsModel
    @Environment(\.scenePhase) private var scenePhase

    private struct Watch: Equatable { let address: String?; let me: Me?; let on: Bool }

    var body: some View {
        ZStack {
            // Form açıksa giriş orada istenir.
            if model.day.signedOut {
                VStack(spacing: 0) {
                    openCard.padding(.horizontal, 20).padding(.top, 12)
                    DiarySignIn(model: model.day)
                }
                .background(Palette.background)
            } else { page }
        }
        // Süreler zamanla değişir; ekran görünürken dakikada bir yenilenir. Oturum kapalıyken istek gönderilmez.
        .task(id: Watch(address: model.address, me: model.day.me, on: reads)) {
            guard reads else { return }
            while !Task.isCancelled {
                await model.load()
                await tasks.load()
                await health.load()
                // Giriş beklenirken paylaşılan belge şimdi açılabilir.
                if model.form == nil, model.day.draft == nil, !tasks.opened { await health.openWaiting() }
                try? await Task.sleep(for: .seconds(60))
            }
        }
        .onChange(of: model.notice) {
            if let notice = model.notice { AccessibilityNotification.Announcement(notice).post() }
        }
        .onChange(of: health.notice) {
            if let notice = health.notice { AccessibilityNotification.Announcement(notice).post() }
        }
        .sheet(isPresented: Binding { model.form != nil } set: { if !$0 { model.close() } }) { CareFormSheet(model: model) }
        .sheet(isPresented: Binding { tasks.opened } set: { if !$0 { tasks.leave() } }) { TaskSheet(model: tasks) }
        .sheet(isPresented: Binding { health.form != nil } set: { if !$0 { health.close() } }) { HealthFormSheet(model: health) }
        .sheet(isPresented: Binding { news.opened } set: { if !$0 { news.leave() } }) { NewsSheet(model: news) }
    }

    /// Günlüğe ulaşılamazken kartın telefondaki kopyası sunulur.
    @ViewBuilder
    private var openCard: some View {
        if OfflineCards.shared.load() != nil {
            Button("Acil durum kartını aç") { OfflineCards.shared.open() }.buttonStyle(PrimaryButtonStyle())
        }
    }

    /// Form açıkken yazılanın altındaki veri değişmesin.
    private var reads: Bool { scenePhase == .active && !model.day.signedOut && model.form == nil && tasks.form == nil && health.form == nil }

    private var page: some View {
        Page {
            VStack(alignment: .leading, spacing: 12) {
                Text("Bakım").type(.title).accessibilityAddTraits(.isHeader).padding(.horizontal, 8).padding(.top, 12)
                if let failure = model.failure {
                    openCard
                    Notice { WarningText("Veri alınamadı.\(model.view.map { " Aşağıdakiler \(formatDateTime($0.now)) durumudur." } ?? "") \(failure)") }
                    Button("Yeniden dene") { Task { await model.load() } }.buttonStyle(SecondaryButtonStyle())
                }
                if let notice = health.notice ?? model.notice { Notice { Text(notice) } }
                if model.day.may("tasks") { TasksCard(model: tasks) }
                if !model.day.may("care"), !model.day.may("card") {
                    if model.day.me == nil {
                        openCard
                        muted("İzinleriniz sunucuya ulaşılınca görünecek.").padding(.horizontal, 8)
                    } else { muted("Bakım kayıtları sizinle paylaşılmıyor.").padding(.horizontal, 8) }
                    if model.day.may("health") { HealthSections(model: health) }
                } else if let view = model.view {
                    CareSections(model: model, health: health, view: view)
                } else if model.failure == nil {
                    ProgressView("Yükleniyor…").frame(maxWidth: .infinity).padding(.top, 120)
                }
                NewsCard(model: news)
            }
            .padding(.horizontal, 12)
        }
    }
}

private struct CareSections: View {
    let model: CareModel
    let health: HealthModel
    let view: CareView

    var body: some View {
        if !model.day.personal {
            Text("Örnek veri. Gerçek sağlık verisi girmeyin.").type(.secondary).foregroundStyle(Palette.textMuted).padding(.horizontal, 8)
        }
        if !view.shares("care") || !view.shares("card") {
            muted((view.shares("care") ? "Acil durum kartı" : "Bakım kayıtları") + " sizinle paylaşılmıyor.").padding(.horizontal, 8)
        }
        if view.shares("care") {
            todos
            RemindersCard(personal: model.day.personal, view: view)
            AlertCheckCard()
            devices
            supplies
            ketone
            exercise
            hypos
            medicines
            checkups
            if model.day.owner {
                TripsSection(model: model, view: view)
                NotesSection(model: model, view: view)
                SleepSection(model: model, view: view)
            }
        }
        if model.day.may("health") { HealthSections(model: health) }
        if view.shares("card") { EmergencyCard(model: model, view: view) }
    }

    private var todos: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Yapılacaklar").sectionTitle()
            if view.todos.isEmpty { muted("Kayıtlarınıza göre bekleyen iş yok.") }
            ForEach(view.todos, id: \.text) { todo in
                Notice { Text(todo.text).fontWeight(todo.level == "caution" ? .regular : .semibold) }
            }
        }
        .card()
    }

    private var devices: some View {
        CareSection(title: "Sensör ve pompa", action: model.write ? "Değişim kaydet" : nil, perform: { model.add(.change) }) {
            ForEach(view.devices, id: \.item) { device in
                CareRow(title: careItems[device.item], about: about(device), value: device.dueAt.map(formatDateTime),
                        status: deviceStatuses[device.status], urgent: device.status == "due" || device.status == "soon",
                        action: model.write ? { model.edit(device.recordId, orAdd: .change, item: device.item) } : nil)
            }
            Text("Vücut bölgeleri").type(.bodyStrong).padding(.top, 8)
            muted(view.nextSite.map { "En uzun süredir dinlenen: \(careSites[$0])" }
                ?? "Takılan yeri yazınca en uzun süredir dinlenen bölge burada görünür.")
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 140), spacing: 8)], spacing: 8) {
                ForEach(view.sites, id: \.site) { site in
                    let next = site.site == view.nextSite
                    VStack(alignment: .leading, spacing: 1) {
                        Text(careSites[site.site]).type(.bodyStrong)
                        muted(site.lastUsedAt.map(formatDate) ?? "Kullanılmadı")
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(12)
                    .overlay {
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .strokeBorder(next ? Palette.accent : Palette.line, lineWidth: next ? 2 : 1)
                    }
                    .accessibilityElement(children: .combine)
                }
            }
        }
    }

    private func about(_ device: CareView.Device) -> String {
        guard let changed = device.changedAt else { return "Değişimi kaydedince süresi izlenir" }
        return "\(formatDateTime(changed)) takıldı\(device.site.map { ", \(careSites[$0])" } ?? "")"
    }

    private var supplies: some View {
        CareSection(title: "Malzeme", action: model.write ? "Malzeme ekle" : nil, perform: { model.add(.supply) }) {
            if view.supplies.isEmpty { muted("Sensör, set, glukagon ve diğer malzemeleri ekleyin; azalınca burada uyarı çıkar.") }
            ForEach(view.supplies, id: \.recordId) { supply in
                CareRow(title: supply.name,
                        about: [carePlaces[supply.place ?? "home"], supply.daysLeft.map { "Yaklaşık \($0) gün yeter" }, supply.expires.map { "Son kullanma \(formatDate($0))" }]
                            .compactMap { $0 }.joined(separator: "\n"),
                        value: "\(supply.remaining) adet", status: supplyStatuses[supply.status], urgent: true, action: edit(supply.recordId, .supply))
            }
            if let stocks = view.stocks, !stocks.isEmpty {
                Text("Hepsi ne zaman biter?").type(.bodyStrong).padding(.top, 8)
                ForEach(stocks, id: \.item) { CareRow(title: $0.name, about: finish($0), value: "Toplam \($0.remaining)") }
            }
        }
    }

    private func finish(_ stock: CareView.Stock) -> String {
        guard let from = stock.finishFrom, let to = stock.finishTo else { return stock.note ?? "" }
        return "Son 90 gündeki değişimlerinize göre \(formatDate(from)) – \(formatDate(to)) arası"
    }

    /// Örnek kayıt düzeltilemez, izni olmayan düzeltemez; satırı düğme olmaz.
    private func edit(_ id: String?, _ kind: CareKind) -> (() -> Void)? {
        !model.write || view.editable(id) == nil ? nil : { model.edit(id, orAdd: kind) }
    }

    private var ketone: some View {
        CareSection(title: "Hastalık ve keton", action: model.write ? "Keton ekle" : nil, perform: { model.add(.ketone) }) {
            if let ketone = view.ketone {
                Text("\(formatNumber(ketone.ketoneMmolL)) mmol/L").type(.question)
                muted(formatDateTime(ketone.at) + (ketone.remeasureDue ? ". Yeniden ölçme zamanı geldi" : ""))
                AdviceBox(advice: ketone.advice)
                if let action = edit(ketone.recordId, .ketone) {
                    Button("Ölçümü düzelt veya sil", action: action).buttonStyle(SecondaryButtonStyle())
                }
            } else {
                muted("Son 24 saatte ölçüm yok. Hastalıkta, kusmada veya şeker iki ölçümde 250 mg/dL'nin üstündeyse keton ölçün.")
            }
        }
    }

    private var exercise: some View {
        CareSection(title: "Egzersiz", action: model.write ? "Egzersiz kaydet" : nil, perform: { model.add(.exercise) }) {
            Button("Başlamadan önce kontrol et") { model.openCheck() }.buttonStyle(PrimaryButtonStyle())
            if let until = view.lowWatchUntil {
                Notice { WarningText("Şeker \(formatDateTime(until)) saatine kadar geç düşebilir. Yatmadan önce ve gece kontrol edin.") }
            }
            ForEach(Array(view.records.filter { $0.kind == "exercise" }.prefix(3)), id: \.id) { record in
                CareRow(title: record.name ?? "", about: formatDateTime(record.at), value: "\(record.minutes ?? 0) dakika", action: edit(record.id, .exercise))
            }
        }
    }

    private var hypos: some View {
        let hypos = view.records.filter { $0.kind == "hypo" }.prefix(3)
        return CareSection(title: "Düşük şeker belirtileri", action: model.write ? "Belirti ekle" : nil, perform: { model.add(.hypo) }) {
            if hypos.isEmpty { muted("Titreme, terleme gibi belirtileri ve yapılanları kaydedin. Ağır olanlar randevu özetinde ayrıca sayılır.") }
            ForEach(Array(hypos), id: \.id) { record in
                CareRow(title: record.text ?? "Belirti yazılmadı", about: formatDateTime(record.at), status: record.severe == true ? "Ağır" : nil,
                        urgent: true, action: edit(record.id, .hypo))
            }
        }
    }

    private var medicines: some View {
        let medicines = view.records.filter { $0.kind == "medicine" }.prefix(5)
        return CareSection(title: "İlaçlar", action: model.write ? "İlaç kaydet" : nil, perform: { model.add(.medicine) }) {
            if medicines.isEmpty { muted("Verilen ilaç ve vitaminleri saatiyle kaydedin. İnsülin günlüğe yazılır.") }
            ForEach(Array(medicines), id: \.id) { record in
                CareRow(title: record.name ?? "", about: [formatDateTime(record.at), record.text].compactMap { $0 }.joined(separator: " · "),
                        action: edit(record.id, .medicine))
            }
        }
    }

    private var checkups: some View {
        let results = view.records.compactMap { record in record.valuePercent.map { "%\(formatNumber($0)) (\(formatDate(record.at)))" } }.prefix(4).reversed()
        return CareSection(title: "Düzenli kontroller", action: model.write ? "Kontrol kaydet" : nil, perform: { model.add(.checkup) }) {
            if !results.isEmpty { muted("HbA1c: \(results.joined(separator: ", "))") }
            ForEach(view.checkups, id: \.test) { checkup in
                CareRow(title: careTests[checkup.test], about: checkup.last.map { "Son: \(formatDate($0))" } ?? "Genelde \(checkup.everyMonths) ayda bir",
                        value: checkup.next.map(formatDate), status: checkupStatuses[checkup.status],
                        urgent: checkup.status == "due" || checkup.status == "soon",
                        action: model.write ? { model.edit(checkup.recordId, orAdd: .checkup, test: checkup.test) } : nil)
            }
            muted("Böbrek, göz, sinir ve kan yağı kontrollerinin ne zaman başlayacağı yaşa ve tanı süresine göre değişir. Aralığı kayıtta değiştirebilirsiniz.")
        }
    }
}

private struct EmergencyCard: View {
    let model: CareModel
    let view: CareView
    private let copies = OfflineCards.shared

    init(model: CareModel, view: CareView) {
        self.model = model
        self.view = view
    }

    var body: some View {
        CareSection(title: "Acil durum kartı", action: model.write ? "Düzenle" : nil, perform: { model.editCard() }) {
            CardContent(view: view.card, status: view.card.status ?? "undated")
            if let address = model.address { copy(address) } else {
                muted("Örnek kart telefonda saklanmaz. Kişisel günlükte kartı internetsiz de açabilirsiniz.")
            }
        }
    }

    @ViewBuilder
    private func copy(_ address: String) -> some View {
        if copies.on {
            muted("Bu telefonda internetsiz de açılır. Uygulama simgesine basılı tutup Acil durum kartı'nı da seçebilirsiniz."
                + (view.card.offlineUntil.map { " Yenilenmezse kopya \(formatDateTime($0)) saatinde silinir." } ?? ""))
            Button("İnternetsiz kopyayı sil") { copies.turnOff() }.buttonStyle(SecondaryButtonStyle())
        } else {
            muted("Kartı internet olmadan ve giriş yapmadan açabilmek için telefonda şifreli bir kopya saklayabilirsiniz. Kilidi açık telefonu eline alan herkes kartı görebilir. Belge ve notlar kopyaya girmez.")
            Button("İnternetsiz de açılsın") { copies.turnOn(address, view) }.buttonStyle(SecondaryButtonStyle())
            if copies.failed { Notice { WarningText("Kopya bu telefona kaydedilemedi. Yeniden deneyin.") } }
        }
    }
}

struct AdviceBox: View {
    let advice: CareAdvice

    var body: some View {
        let fine = advice.level == "ok"
        VStack(alignment: .leading, spacing: 8) {
            Text(advice.title).type(advice.level == "emergency" ? .section : .bodyStrong)
            ForEach(advice.steps, id: \.self) { Text("• \($0)").type(.body) }
        }
        .foregroundStyle(fine ? Palette.text : Palette.noticeText)
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(14)
        .background(fine ? Palette.accentSoft : Palette.noticeBackground, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    }
}

@MainActor
func muted(_ text: String) -> some View { Text(text).type(.secondary).foregroundStyle(Palette.textMuted) }

struct CareSection<Content: View>: View {
    let title: String
    /// Kayıt ekleyemeyen kişide düğme görünmez.
    let action: String?
    let perform: () -> Void
    @ViewBuilder let content: Content

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text(title).sectionTitle()
                Spacer(minLength: 12)
                if let action {
                    Button(action, action: perform)
                        .type(TypeStyle(size: 15, weight: .semibold))
                        .foregroundStyle(Palette.accent)
                        .frame(minHeight: 44)
                        .multilineTextAlignment(.trailing)
                }
            }
            content
        }
        .card()
    }
}

/// Liste satırı. Büyük yazıda değer, metnin altına geçer.
struct CareRow: View {
    let title: String
    let about: String
    var value: String?
    var status: String?
    var urgent = false
    var action: (() -> Void)?
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        if let action { Button(action: action) { row }.buttonStyle(.plain) } else { row.accessibilityElement(children: .combine) }
    }

    private var row: some View {
        let big = typeSize.isAccessibilitySize
        let layout = big ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout(spacing: 12))
        return layout {
            VStack(alignment: .leading, spacing: 1) {
                Text(title).type(.bodyStrong)
                if !about.isEmpty { muted(about) }
            }
            .multilineTextAlignment(.leading)
            .frame(maxWidth: .infinity, alignment: .leading)
            VStack(alignment: big ? .leading : .trailing, spacing: 2) {
                if let value { Text(value).type(.bodyStrong) }
                if let status {
                    if urgent {
                        Text(status).type(TypeStyle(size: 14, weight: .semibold)).foregroundStyle(Palette.noticeText)
                            .padding(.horizontal, 8).padding(.vertical, 2)
                            .background(Palette.noticeBackground, in: RoundedRectangle(cornerRadius: 11, style: .continuous))
                    } else { muted(status) }
                }
            }
            .multilineTextAlignment(big ? .leading : .trailing)
        }
        .padding(.vertical, 8)
        .frame(minHeight: 56)
        .contentShape(Rectangle())
        .rowLine()
    }
}
