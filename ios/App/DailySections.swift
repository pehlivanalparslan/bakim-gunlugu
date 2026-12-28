import BakimCore
import SwiftUI

struct TripsSection: View {
    let model: CareModel
    let view: CareView

    var body: some View {
        CareSection(title: tr("Seyahat hazırlığı"), action: tr("Seyahat ekle"), perform: { model.add(.trip) }) {
            let trips = view.trips ?? []
            if trips.isEmpty { muted(tr("Nereye ve ne zaman gideceğinizi yazın; yapılacaklar günlere bölünür, gereken malzeme iki katıyla hesaplanır.")) }
            ForEach(trips, id: \.recordId) { trip in TripRows(model: model, trip: trip, own: view.editable(trip.recordId) != nil) }
        }
    }
}

private struct TripRows: View {
    let model: CareModel
    let trip: CareView.Trip
    let own: Bool

    var body: some View {
        Text(trip.title).type(.bodyStrong)
        muted(tr("{0} – {1}, {2} gün. {3}/{4} hazır.", formatDayMonth(trip.startsOn), formatDayMonth(trip.endsOn), trip.days, trip.doneCount, trip.size))
        if let steps = trip.steps, !steps.isEmpty {
            Text(tr("Yola çıkmadan ve yolda")).type(.bodyStrong)
            VStack(alignment: .leading, spacing: 0) {
                ForEach(steps, id: \.code) { row($0.code, $0.label, $0.done) }
            }
        }
        Text(tr("Çanta")).type(.bodyStrong)
        VStack(alignment: .leading, spacing: 0) {
            ForEach(trip.items, id: \.code) { row($0.code, $0.label, $0.done) }
        }
        if let guides = trip.guides, !guides.isEmpty {
            Text(tr("Bilmeniz gerekenler")).type(.bodyStrong)
            ForEach(guides, id: \.title) { guide($0) }
        }
        if let note = trip.note { muted(note) }
        if own {
            Button(tr("Seyahati düzenle")) { model.edit(trip.recordId, orAdd: .trip) }.buttonStyle(SecondaryButtonStyle())
        } else { muted(tr("Örnek seyahat; işaretlenemez.")) }
    }

    private func row(_ code: String, _ label: String, _ done: Bool) -> some View {
        Button { Task { await model.toggle(trip: trip.recordId, code) } } label: {
            HStack(spacing: 12) {
                Image(systemName: done ? "checkmark.square.fill" : "square")
                    .font(.system(size: 22)).foregroundStyle(done ? Palette.accent : Palette.textMuted).accessibilityHidden(true)
                Text(label).type(.body).multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.vertical, 6)
            .frame(minHeight: 44)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityValue(done ? tr("Hazır") : tr("Hazır değil"))
        .disabled(!own || model.busy)
    }

    /// Başlığa dokununca açılır; kuralların altında kaynakları vardır.
    private func guide(_ guide: CareView.Trip.Guide) -> some View {
        DisclosureGroup {
            VStack(alignment: .leading, spacing: 8) {
                ForEach(guide.lines, id: \.self) { Text(verbatim: "• " + $0).type(.body).frame(maxWidth: .infinity, alignment: .leading) }
                muted(tr("Kaynaklar:"))
                ForEach(guide.sources, id: \.url) { source in
                    if let url = URL(string: source.url) {
                        Link(source.name, destination: url).type(.secondary).foregroundStyle(Palette.accent).multilineTextAlignment(.leading).frame(minHeight: 44)
                    }
                }
            }
            .padding(.top, 4)
        } label: {
            Text(guide.title).type(.bodyStrong).foregroundStyle(Palette.text).multilineTextAlignment(.leading).frame(minHeight: 44)
        }
        .tint(Palette.accent)
    }
}

/// Yük notu ve doktora sorular. Paylaşım kişinin seçimidir; puan veya yorum yoktur.
struct NotesSection: View {
    let model: CareModel
    let view: CareView

    var body: some View {
        CareSection(title: tr("Notlar ve sorular"), action: tr("Soru ekle"), perform: { model.add(.question) }) {
            Text(tr("Doktora sorularım")).type(.bodyStrong)
            rows(.question)
            Text(tr("Bugün beni zorlayan neydi?")).type(.bodyStrong).padding(.top, 8)
            rows(.note)
            Button(tr("Not ekle")) { model.add(.note) }.buttonStyle(SecondaryButtonStyle())
            muted(tr("İsteğe bağlıdır. Randevu özetine yalnız seçtikleriniz girer; özet Rapor sekmesindeki Randevu bölümündedir."))
        }
    }

    private func rows(_ kind: CareKind) -> some View {
        ForEach(Array(view.records.filter { $0.kind == kind.rawValue }.prefix(5)), id: \.id) { record in
            CareRow(title: record.text ?? "", about: formatDayMonth(String(record.at.prefix(10))), status: record.share == true ? tr("Özete girecek") : tr("Yalnız burada"),
                    action: view.editable(record.id) == nil ? nil : { model.edit(record.id, orAdd: kind) })
        }
    }
}

/// Uyku kayıtları; vardiyalı çalışan için rapor bunları kullanır.
struct SleepSection: View {
    let model: CareModel
    let view: CareView

    var body: some View {
        CareSection(title: tr("Uyku"), action: tr("Uyku kaydet"), perform: { model.add(.sleep) }) {
            muted(tr("Vardiyalı veya düzensiz uyuyorsanız kaydedin; Rapor sekmesindeki Uyku bölümü şekeri kendi uykunuza göre ayırır."))
            ForEach(Array(view.records.filter { $0.kind == "sleep" }.prefix(3)), id: \.id) { record in
                CareRow(title: formatDateTime(record.at), about: tr("Uykunun başı"), value: formatLength(record.minutes ?? 0),
                        action: view.editable(record.id) == nil ? nil : { model.edit(record.id, orAdd: .sleep) })
            }
        }
    }
}

/// Şekerin takvim günü yerine kişinin uykusuna göre dağılımı; vardiyalı çalışan için.
struct SleepContent: View {
    let report: SleepReport
    let model: DayModel
    let reload: () -> Void

    var body: some View {
        muted(tr("{0} – {1}. Gece yarısını aşan uyku tek uyku sayılır.{2}", formatDayMonth(report.from), formatDayMonth(report.to), model.personal ? "" : tr(" Örnek veri.")))
            .padding(.horizontal, 8)
        ForEach(report.notes, id: \.self) { note in Notice { WarningText(note) } }
        if !report.groups.isEmpty { groups.card() }
        HoursForm(usual: report.usual, model: model, saved: reload).card()
        VStack(alignment: .leading, spacing: 10) {
            Text(tr("Uykular")).sectionTitle()
            ForEach(report.sleeps, id: \.start) { CareRow(title: $0.title, about: $0.text, status: $0.recordId == nil ? tr("Alışılmış saat") : tr("Kaydınız")) }
            muted(tr("Uykuyu Bakım sekmesinden kaydedebilir, düzeltebilir ve silebilirsiniz."))
        }
        .card()
    }

    private var groups: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(tr("Uykuda ve uyanıkken")).sectionTitle()
            ForEach(report.groups, id: \.code) { group in
                VStack(alignment: .leading, spacing: 2) {
                    Text(group.title).type(.bodyStrong)
                    Text(group.text).type(.body)
                    if let about = group.about { muted(about) }
                }
                .accessibilityElement(children: .combine)
            }
            muted(tr("Hedef {0}–{1} mg/dL. Her ölçüm tek dönemde sayılır.", report.target.lowMgDl, report.target.highMgDl))
        }
    }
}

private struct HoursForm: View {
    let usual: SleepHours?
    let model: DayModel
    let saved: () -> Void
    @State private var open = false
    @State private var sleepAt = "23:00"
    @State private var wakeAt = "07:00"
    @State private var busy = false
    @State private var error: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(tr("Alışılmış uyku saati")).sectionTitle()
            muted(tr("Uyku kaydı olmayan günlerde kullanılır. Vardiya değişen günlerde uykuyu ayrıca kaydedin."))
            if open {
                VStack(spacing: 0) {
                    picker(tr("Uyku"), $sleepAt)
                    picker(tr("Uyanma"), $wakeAt)
                }
                .turkishPicker()
                if let error { Notice { WarningText(error) } }
                Button(tr("Saatleri kaydet")) { save() }.buttonStyle(PrimaryButtonStyle())
                Button(tr("Vazgeç")) { open = false }.buttonStyle(SecondaryButtonStyle())
            } else {
                Text(usual.map { "\($0.sleepAt) – \($0.wakeAt)" } ?? tr("Yazılmadı")).type(.bodyStrong)
                Button(usual == nil ? tr("Uyku saatini yaz") : tr("Uyku saatini değiştir")) {
                    if let usual { (sleepAt, wakeAt) = (usual.sleepAt, usual.wakeAt) }
                    error = nil
                    open = true
                }
                .buttonStyle(SecondaryButtonStyle())
            }
        }
        .disabled(busy)
    }

    private func picker(_ label: String, _ time: Binding<String>) -> some View {
        DatePicker(label, selection: Binding { date("2026-01-01T\(time.wrappedValue):00+03:00") } set: { time.wrappedValue = turkeyTime($0) },
                   displayedComponents: .hourAndMinute)
            .pickerRow()
    }

    private func save() {
        let hours = SleepHours(sleepAt: sleepAt, wakeAt: wakeAt)
        busy = true
        error = nil
        Task {
            do {
                try await model.request { try await $0.saveSleepHours(hours) }
                open = false
                saved()
            } catch { self.error = (error as? DiaryError)?.message }
            busy = false
        }
    }
}

/// Doktora götürülecek özet. Uygulama kendisi göndermez; kişi paylaşım ekranından seçer.
struct VisitContent: View {
    let summary: VisitSummary
    let personal: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(tr("Randevu özeti")).sectionTitle()
            muted([summary.name, "\(formatDayMonth(summary.from)) – \(formatDayMonth(summary.to))", tr("{0} durumudur", formatDateTime(summary.now)),
                   personal ? nil : tr("Örnek veri")].compactMap { $0 }.joined(separator: ". ") + ".")
            title(tr("Sorularım"))
            if summary.questions.isEmpty { muted(tr("Soru seçilmedi. Bakım sekmesindeki Notlar ve sorular bölümünden en çok 3 soru ekleyebilirsiniz.")) }
            ForEach(Array(summary.questions.enumerated()), id: \.offset) { index, question in Text("\(index + 1). \(question)").type(.body) }
            ForEach(summary.sections, id: \.title) { section in
                title(section.title)
                ForEach(section.lines, id: \.self) { Text("• \($0)").type(.body) }
            }
            muted(tr("Kayıtlardan kendiliğinden hazırlandı; tıbbi değerlendirme değildir. Raporlar, belgeler ve seçilmeyen notlar eklenmedi. Tek sayfa çıktı için web ekranını kullanın."))
            ShareLink(item: summary.shareText) { Text(tr("Metni paylaş")) }.buttonStyle(SecondaryButtonStyle())
        }
        .card()
    }

    private func title(_ text: String) -> some View { Text(text).type(.bodyStrong).padding(.top, 4).accessibilityAddTraits(.isHeader) }
}
