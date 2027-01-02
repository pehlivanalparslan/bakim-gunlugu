import AVFoundation
import BakimCore
import SwiftUI

/// Bakım'daki "Uzman görüşmesi" kartı. Sunucuda kapalıysa hiç görünmez.
struct AppointmentsCard: View {
    let model: AppointmentsModel

    var body: some View {
        if let view = model.view {
            CareSection(title: tr("Uzman görüşmesi"), action: view.mayBook && !view.needsPlan ? tr("Randevu al") : nil, perform: { Task { await model.startBooking() } }) {
                Emergency(view: view)
                if view.sample { SampleNote() }
                if model.stale {
                    Notice { WarningText(tr("Randevular yenilenemedi.")) }
                    Button(tr("Yeniden dene")) { Task { await model.load() } }.buttonStyle(SecondaryButtonStyle())
                }
                if let notice = model.notice { Notice { Text(notice) } }
                if view.ahead.isEmpty { muted(tr("Diyabetle ilgilenen doktor, hemşire ve diyetisyenle görüntülü görüşme için saat seçin. Hangi kayıtları göreceğine siz karar verirsiniz.")) }
                if view.needsPlan { muted(tr("Yeni görüntülü randevu bireysel ve aile paketindedir. Alınmış randevular paketten bağımsız sürer.")) }
                ForEach(view.ahead, content: row)
                if !view.past.isEmpty {
                    Text(tr("Önceki randevular")).type(.bodyStrong).padding(.top, 8)
                    ForEach(view.past, content: row)
                }
            }
        }
    }

    private func row(_ appointment: Appointment) -> some View {
        CareRow(title: appointment.professional.name, about: "\(appointment.professional.kindName) · \(appointment.visitName)", value: formatDateTime(appointment.startsAt),
                status: appointment.status, urgent: appointment.joinable, action: { model.open(appointment) })
    }
}

private struct SampleNote: View {
    var body: some View { Notice { WarningText(tr("Örnek bölüm: uzmanlar ve saatler uydurmadır, randevu kimseye gitmez, karşınıza kimse çıkmaz.")) } }
}

private struct Emergency: View {
    let view: AppointmentsView

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Notice {
                VStack(alignment: .leading, spacing: 4) {
                    Text(tr("Acil durumda önce 112.")).fontWeight(.semibold)
                    Text(view.emergency)
                }
            }
            // iPhone aramadan önce onay ister.
            Link(destination: URL(string: "tel:112")!) {
                Label(tr("112'yi ara"), systemImage: "phone").type(.bodyStrong).foregroundStyle(Palette.accent)
                    .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(Rectangle())
            }
        }
    }
}

/// Randevu alma, randevunun ayrıntısı ve görüşme.
struct AppointmentSheet: View {
    let model: AppointmentsModel
    /// Ekran kapanırken modeldeki sayfa silinmiştir; son hali görünür kalsın.
    @State private var shown: AppointmentPage?

    var body: some View {
        ZStack {
            if model.day.signedOut { DiarySignIn(model: model.day) { model.close() } } else if let page = model.page ?? shown, let view = model.view { content(page, view) }
        }
        .onChange(of: model.page, initial: true) { if let page = model.page { shown = page } }
        // Yazılanlar kaybolmasın, süren görüşme kesilmesin.
        .interactiveDismissDisabled()
    }

    @ViewBuilder
    private func content(_ page: AppointmentPage, _ view: AppointmentsView) -> some View {
        switch page {
        case .people(let people, let kind): PeopleList(model: model, view: view, people: people, kind: kind)
        case .profile(let person, _): ProfilePage(model: model, view: view, person: person).id(person.id)
        case .booking(let draft, let records): BookingPage(model: model, view: view, draft: draft, records: records)
        case .details(let id, let changing, let records):
            if let appointment = view.appointments.first(where: { $0.id == id }) {
                DetailsPage(model: model, view: view, appointment: appointment, changing: changing, records: records)
            }
        case .call(let call, let who): CallScreen(page: call, who: who, onLeft: model.left)
        }
    }
}

/// Başlık, kaydırılan içerik ve altta kalan düğmeler.
private struct AppointmentLayout<Content: View, Actions: View>: View {
    let model: AppointmentsModel
    let title: String
    @ViewBuilder let content: Content
    @ViewBuilder let actions: Actions

    var body: some View {
        Page {
            VStack(alignment: .leading, spacing: 20) {
                SheetHeader(title: title, closeLabel: tr("Kapat")) { model.close() }
                VStack(alignment: .leading, spacing: 20) { content }.padding(.horizontal, 20)
            }
        }
        .scrollDismissesKeyboard(.interactively)
        .safeAreaInset(edge: .bottom, spacing: 0) {
            VStack(spacing: 12) {
                if let notice = model.notice { Notice { Text(notice) } }
                if let message = model.message { Notice { WarningText(message) } }
                actions
            }
            .frame(maxWidth: 600)
            .padding(.horizontal, 20)
            .padding(.vertical, 12)
            .frame(maxWidth: .infinity)
            .background(Palette.background)
        }
        .disabled(model.busy)
        .onChange(of: model.message) { if let message = model.message { AccessibilityNotification.Announcement(message).post() } }
    }
}

private struct Part<Content: View>: View {
    let title: String
    @ViewBuilder let content: Content

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(title).sectionTitle()
            content
        }
    }
}

private func fact(_ label: String, _ value: String) -> some View {
    VStack(alignment: .leading, spacing: 1) {
        muted(label)
        Text(value).type(.body)
    }
    .accessibilityElement(children: .combine)
}

private struct PeopleList: View {
    let model: AppointmentsModel
    let view: AppointmentsView
    let people: [Professional]?
    let kind: String?

    var body: some View {
        AppointmentLayout(model: model, title: tr("Randevu al")) {
            Emergency(view: view)
            if view.sample { SampleNote() }
            if let people {
                Chips(options: [tr("Hepsi")] + view.kinds.map(\.name), chosen: kind.map { kind in (view.kinds.firstIndex { $0.code == kind } ?? -1) + 1 } ?? 0) {
                    model.filter($0 == 0 ? nil : view.kinds[$0 - 1].code)
                }
                VStack(spacing: 0) {
                    ForEach(people.filter { kind == nil || $0.kind == kind }) { person in
                        CareRow(title: person.name, about: "\(person.kindName) · \(person.specialty)", value: person.slots?.first.map(formatDateTime),
                                status: person.slots?.isEmpty == false ? tr("İlk boş saat") : tr("Boş saat yok"), action: { model.choose(person) })
                    }
                }
            } else if model.message == nil { ProgressView(tr("Yükleniyor…")).frame(maxWidth: .infinity) }
        } actions: {
            if model.message != nil { Button(tr("Yeniden dene")) { Task { await model.loadPeople() } }.buttonStyle(SecondaryButtonStyle()) }
        }
    }
}

private struct ProfilePage: View {
    let model: AppointmentsModel
    let view: AppointmentsView
    let person: Professional
    @State private var chosen: String?

    var body: some View {
        let days = person.slotDays
        let day = chosen.flatMap { days.contains($0) ? $0 : nil } ?? days.first
        AppointmentLayout(model: model, title: person.name) {
            Text("\(person.kindName) · \(person.specialty)").type(.bodyStrong)
            if view.sample { SampleNote() }
            if let about = person.about { Text(about).type(.body) }
            fact(tr("Diller"), person.languageNames)
            fact(tr("Görüşme"), tr("Görüntülü, {0} dakika", person.minutes))
            if let institution = person.institution { fact(tr("Kurum"), institution.name) }
            if let day {
                let slots = person.slots(on: day)
                Part(title: tr("Gün")) {
                    Chips(options: days.map { "\(formatDayMonth($0)) \(dayTitle($0, today: ""))" }, chosen: days.firstIndex(of: day)) { chosen = days[$0] }
                }
                Part(title: tr("Boş saatler")) { Chips(options: slots.map(formatTime), chosen: nil) { model.choose(slot: slots[$0]) } }
                muted(tr("Saatler Türkiye saatidir."))
            } else { muted(tr("Önümüzdeki 14 günde boş saat yok.")) }
        } actions: {
            Button(tr("Başka uzman seç")) { model.otherPerson() }.buttonStyle(SecondaryButtonStyle())
        }
    }
}

private struct BookingPage: View {
    let model: AppointmentsModel
    let view: AppointmentsView
    let draft: BookingDraft
    let records: SharedRecords?
    @FocusState private var writing: Bool

    private func bind<Value>(_ path: WritableKeyPath<BookingDraft, Value>) -> Binding<Value> {
        Binding { draft[keyPath: path] } set: { value in
            var next = draft
            next[keyPath: path] = value
            model.change(next)
        }
    }

    var body: some View {
        let reason = Binding { draft.reason } set: { bind(\.reason).wrappedValue = String($0.prefix(BookingDraft.maxReason)) }
        AppointmentLayout(model: model, title: draft.person.name) {
            Text(tr("{0}, {1} dakika, görüntülü görüşme", formatDateTime(draft.slot), draft.person.minutes)).type(.bodyStrong)
            Emergency(view: view)
            if view.sample { SampleNote() }
            VStack(alignment: .leading, spacing: 8) {
                let label = tr("Ne konuşmak istiyorsunuz? (isteğe bağlı)")
                InputField(label: label, focused: writing) {
                    TextField(label, text: reason, prompt: Text(verbatim: "")).accessibilityLabel(label).submitLabel(.done).focused($writing)
                }
                DictateNote(text: reason, limit: BookingDraft.maxReason)
            }
            SharingFields(model: model, view: view, person: draft.person.name, value: draft.sharing, records: records) { bind(\.sharing).wrappedValue = $0 }
            Part(title: tr("Görüşmeden önce bilin")) { ForEach(view.notice.lines, id: \.self) { Text("• \($0)").type(.body) } }
            Toggle(tr("Durum acil değil"), isOn: bind(\.notEmergency)).type(.body)
            Toggle(tr("Bilgilendirmeyi okudum, uzaktan görüşmeyi kabul ediyorum"), isOn: bind(\.informed)).type(.body)
        } actions: {
            Button(tr("Randevuyu al")) { Task { await model.book() } }.buttonStyle(PrimaryButtonStyle())
            Button(tr("Başka saat seç")) { Task { await model.otherSlot() } }.buttonStyle(SecondaryButtonStyle())
        }
    }
}

private struct SharingFields: View {
    let model: AppointmentsModel
    let view: AppointmentsView
    let person: String
    let value: SharingInput
    let records: SharedRecords?
    let change: (SharingInput) -> Void

    var body: some View {
        Part(title: tr("Hangi kayıtları görsün?")) {
            muted(tr("Seçmezseniz hiçbir kayıt gösterilmez. Randevudan sonra da değiştirebilir, istediğiniz an durdurabilirsiniz."))
            ForEach(view.parts, id: \.code) { part in
                VStack(alignment: .leading, spacing: 2) {
                    Toggle(part.name, isOn: Binding { value.parts.contains(part.code) } set: { _ in change(value.toggled(part.code)) }).type(.body).disabled(!part.allowed)
                    muted(part.allowed ? part.description : tr("Bu kayıtlar sizinle paylaşılmadığı için seçilemez."))
                }
            }
            if !value.parts.isEmpty {
                Text(tr("Kayıtların dönemi")).type(.bodyStrong)
                Chips(options: view.days.map { tr("Son {0} gün", $0) }, chosen: view.days.firstIndex(of: value.days)) { change(value.within(days: view.days[$0])) }
                Text(tr("Ne zaman kapansın?")).type(.bodyStrong)
                Chips(options: view.keeps.map(\.name), chosen: view.keeps.firstIndex { $0.code == value.keep }) { change(value.until(view.keeps[$0].code)) }
                muted(tr("Kayıtlar randevudan 1 gün önce görünür olur ve o andaki hâliyle gösterilir."))
                Button(tr("Uzmanın göreceğine bak")) { Task { await model.preview() } }.buttonStyle(SecondaryButtonStyle())
                if let records { RecordsCard(records: records) }
                Toggle(tr("Seçtiğim sağlık kayıtlarının {0} tarafından, seçtiğim süre boyunca görülmesine açık rıza veriyorum", person), isOn: Binding { value.consent } set: { on in
                    var next = value
                    next.consent = on
                    change(next)
                }).type(.body)
            }
        }
    }
}

private struct RecordsCard: View {
    let records: SharedRecords

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(tr("Uzmanın göreceği kayıtlar")).type(.bodyStrong).accessibilityAddTraits(.isHeader)
            if records.sections.isEmpty { muted(tr("Seçilen dönemde gösterilecek kayıt yok.")) }
            ForEach(Array(records.sections.enumerated()), id: \.offset) { _, section in
                VStack(alignment: .leading, spacing: 4) {
                    Text(section.title).type(.bodyStrong)
                    ForEach(Array(section.lines.enumerated()), id: \.offset) { _, line in muted(line) }
                }
            }
        }
        .card()
    }
}

private struct DetailsPage: View {
    let model: AppointmentsModel
    let view: AppointmentsView
    let appointment: Appointment
    let changing: SharingInput?
    let records: SharedRecords?
    @State private var joining = false
    @State private var asking = false

    private var live: RecordSharing? { appointment.sharing.flatMap { $0.ended ? nil : $0 } }

    var body: some View {
        let person = appointment.professional
        AppointmentLayout(model: model, title: person.name) {
            if view.sample { SampleNote() }
            if appointment.state == "cancelled" { Notice { Text(tr("Bu randevu iptal edildi.")) } }
            fact(tr("Zaman"), "\(formatDateTime(appointment.startsAt)) – \(formatTime(appointment.endsAt))")
            fact(tr("Uzman"), "\(person.kindName), \(person.specialty)")
            fact(tr("Görüşme"), appointment.visitName)
            if let institution = person.institution { fact(tr("Kurum"), "\(institution.name), \(institution.address)") }
            fact(tr("Randevuyu alan"), appointment.bookedBy)
            if let reason = appointment.reason { fact(tr("Konu"), reason) }
            if appointment.state == "upcoming", let from = appointment.joinFrom { Text(tr("Katılma düğmesi {0} saatinde açılır.", formatDateTime(from))).type(.body) }
            if appointment.joinable, joining { before }
            sharing
            if view.mayBook, appointment.cancellable(now: view.now) {
                Button(tr("Randevuyu iptal et")) { asking = true }.buttonStyle(SecondaryButtonStyle())
                    .confirmationDialog(tr("Randevu iptal edilsin mi?"), isPresented: $asking, titleVisibility: .visible) {
                        Button(tr("Evet, iptal et"), role: .destructive) { Task { await model.cancel() } }
                        Button(tr("Hayır, kalsın"), role: .cancel) {}
                    } message: { Text(tr("Saat başkasına açılır ve kayıt paylaşımı biter.")) }
            }
        } actions: {
            if appointment.joinable, !joining { Button(tr("Görüşmeye katıl")) { joining = true }.buttonStyle(PrimaryButtonStyle()) }
        }
        // Katılma düğmesi ekran açıkken de zamanında görünsün.
        .task {
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(30))
                if !Task.isCancelled { await model.load() }
            }
        }
    }

    private var before: some View {
        Part(title: tr("Katılmadan önce")) {
            Emergency(view: view)
            Text("• " + tr("Kamera ve mikrofonunuz açılır; görüşme sırasında kapatabilirsiniz.")).type(.body)
            Text("• " + tr("Görüşme kaydedilmez. Yanınızda başka biri varsa uzmana söyleyin.")).type(.body)
            Button(tr("Acil değil, katıl")) {
                Task {
                    // İzin verilmese de görüşmeye girilir; eksik olan görüşme ekranında yazar.
                    _ = await AVCaptureDevice.requestAccess(for: .video)
                    _ = await AVCaptureDevice.requestAccess(for: .audio)
                    await model.join()
                }
            }
            .buttonStyle(PrimaryButtonStyle())
            Button(tr("Vazgeç")) { joining = false }.buttonStyle(SecondaryButtonStyle())
        }
    }

    private var sharing: some View {
        Part(title: tr("Kayıt paylaşımı")) {
            Text(live?.text ?? (appointment.sharing == nil ? tr("Hiçbir kayıt paylaşılmıyor.") : tr("Paylaşım bitti. Uzman artık hiçbir kaydı göremez."))).type(.body)
            if let live { muted(tr("Rızayı veren: {0}", live.givenBy)) }
            if let changing {
                SharingFields(model: model, view: view, person: appointment.professional.name, value: changing, records: records) { model.change($0) }
                Button(tr("Paylaşımı kaydet")) { Task { await model.saveSharing() } }.buttonStyle(PrimaryButtonStyle())
                Button(tr("Vazgeç")) { model.change(nil as SharingInput?) }.buttonStyle(SecondaryButtonStyle())
            } else {
                if let records { RecordsCard(records: records) } else if live?.open == true {
                    Button(tr("Şu anda gördüklerine bak")) { Task { await model.showShared() } }.buttonStyle(SecondaryButtonStyle())
                }
                if view.mayBook, appointment.ahead {
                    Button(live == nil ? tr("Kayıt paylaş") : tr("Paylaşımı değiştir")) { model.startSharing() }.buttonStyle(SecondaryButtonStyle())
                }
                if view.mayBook, live != nil { Button(tr("Paylaşımı durdur")) { Task { await model.stopSharing() } }.buttonStyle(SecondaryButtonStyle()) }
            }
        }
    }
}
