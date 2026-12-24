import BakimCore
import SwiftUI

struct TripsSection: View {
    let model: CareModel
    let view: CareView

    var body: some View {
        CareSection(title: "Seyahat hazırlığı", action: "Seyahat ekle", perform: { model.add(.trip) }) {
            let trips = view.trips ?? []
            if trips.isEmpty { muted("Gidiş ve dönüş gününü yazın; gereken set ve sensör sayısı iki katıyla hesaplanır.") }
            ForEach(trips, id: \.recordId) { trip in
                let own = view.editable(trip.recordId) != nil
                Text(trip.name).type(.bodyStrong)
                muted("\(formatDayMonth(trip.startsOn)) – \(formatDayMonth(trip.endsOn)), \(trip.days) gün. \(trip.items.filter(\.done).count)/\(trip.items.count) hazır.")
                VStack(alignment: .leading, spacing: 0) {
                    ForEach(trip.items, id: \.code) { item in
                        Button { Task { await model.toggle(trip: trip.recordId, item.code) } } label: { row(item) }
                            .buttonStyle(.plain)
                            .accessibilityValue(item.done ? "Hazır" : "Hazır değil")
                            .disabled(!own || model.busy)
                    }
                }
                if own {
                    Button("Seyahati düzenle") { model.edit(trip.recordId, orAdd: .trip) }.buttonStyle(SecondaryButtonStyle())
                } else { muted("Örnek seyahat; işaretlenemez.") }
            }
        }
    }

    private func row(_ item: CareView.Trip.Item) -> some View {
        HStack(spacing: 12) {
            Image(systemName: item.done ? "checkmark.square.fill" : "square")
                .font(.system(size: 22)).foregroundStyle(item.done ? Palette.accent : Palette.textMuted).accessibilityHidden(true)
            Text(item.label).type(.body).multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.vertical, 6)
        .frame(minHeight: 44)
        .contentShape(Rectangle())
    }
}

/// Yük notu ve doktora sorular. Paylaşım kişinin seçimidir; puan veya yorum yoktur.
struct NotesSection: View {
    let model: CareModel
    let view: CareView

    var body: some View {
        CareSection(title: "Notlar ve sorular", action: "Soru ekle", perform: { model.add(.question) }) {
            Text("Doktora sorularım").type(.bodyStrong)
            rows(.question)
            Text("Bugün beni zorlayan neydi?").type(.bodyStrong).padding(.top, 8)
            rows(.note)
            Button("Not ekle") { model.add(.note) }.buttonStyle(SecondaryButtonStyle())
            muted("İsteğe bağlıdır. Randevu özetine yalnız seçtikleriniz girer; özet Rapor sekmesindeki Randevu bölümündedir.")
        }
    }

    private func rows(_ kind: CareKind) -> some View {
        ForEach(Array(view.records.filter { $0.kind == kind.rawValue }.prefix(5)), id: \.id) { record in
            CareRow(title: record.text ?? "", about: formatDayMonth(String(record.at.prefix(10))), status: record.share == true ? "Özete girecek" : "Yalnız burada",
                    action: view.editable(record.id) == nil ? nil : { model.edit(record.id, orAdd: kind) })
        }
    }
}

/// Uyku kayıtları; vardiyalı çalışan için rapor bunları kullanır.
struct SleepSection: View {
    let model: CareModel
    let view: CareView

    var body: some View {
        CareSection(title: "Uyku", action: "Uyku kaydet", perform: { model.add(.sleep) }) {
            muted("Vardiyalı veya düzensiz uyuyorsanız kaydedin; Rapor sekmesindeki Uyku bölümü şekeri kendi uykunuza göre ayırır.")
            ForEach(Array(view.records.filter { $0.kind == "sleep" }.prefix(3)), id: \.id) { record in
                CareRow(title: formatDateTime(record.at), about: "Uykunun başı", value: formatLength(record.minutes ?? 0),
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
        muted("\(formatDayMonth(report.from)) – \(formatDayMonth(report.to)). Gece yarısını aşan uyku tek uyku sayılır.\(model.personal ? "" : " Örnek veri.")")
            .padding(.horizontal, 8)
        ForEach(report.notes, id: \.self) { note in Notice { WarningText(note) } }
        if !report.groups.isEmpty { groups.card() }
        HoursForm(usual: report.usual, model: model, saved: reload).card()
        VStack(alignment: .leading, spacing: 10) {
            Text("Uykular").sectionTitle()
            ForEach(report.sleeps, id: \.start) { CareRow(title: $0.title, about: $0.text, status: $0.recordId == nil ? "Alışılmış saat" : "Kaydınız") }
            muted("Uykuyu Bakım sekmesinden kaydedebilir, düzeltebilir ve silebilirsiniz.")
        }
        .card()
    }

    private var groups: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("Uykuda ve uyanıkken").sectionTitle()
            ForEach(report.groups, id: \.code) { group in
                VStack(alignment: .leading, spacing: 2) {
                    Text(group.title).type(.bodyStrong)
                    Text(group.text).type(.body)
                    if let about = group.about { muted(about) }
                }
                .accessibilityElement(children: .combine)
            }
            muted("Hedef \(report.target.lowMgDl)–\(report.target.highMgDl) mg/dL. Her ölçüm tek dönemde sayılır.")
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
            Text("Alışılmış uyku saati").sectionTitle()
            muted("Uyku kaydı olmayan günlerde kullanılır. Vardiya değişen günlerde uykuyu ayrıca kaydedin.")
            if open {
                VStack(spacing: 0) {
                    picker("Uyku", $sleepAt)
                    picker("Uyanma", $wakeAt)
                }
                .turkishPicker()
                if let error { Notice { WarningText(error) } }
                Button("Saatleri kaydet") { save() }.buttonStyle(PrimaryButtonStyle())
                Button("Vazgeç") { open = false }.buttonStyle(SecondaryButtonStyle())
            } else {
                Text(usual.map { "\($0.sleepAt) – \($0.wakeAt)" } ?? "Yazılmadı").type(.bodyStrong)
                Button(usual == nil ? "Uyku saatini yaz" : "Uyku saatini değiştir") {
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
            Text("Randevu özeti").sectionTitle()
            muted([summary.name, "\(formatDayMonth(summary.from)) – \(formatDayMonth(summary.to))", "\(formatDateTime(summary.now)) durumudur",
                   personal ? nil : "Örnek veri"].compactMap { $0 }.joined(separator: ". ") + ".")
            title("Sorularım")
            if summary.questions.isEmpty { muted("Soru seçilmedi. Bakım sekmesindeki Notlar ve sorular bölümünden en çok 3 soru ekleyebilirsiniz.") }
            ForEach(Array(summary.questions.enumerated()), id: \.offset) { index, question in Text("\(index + 1). \(question)").type(.body) }
            ForEach(summary.sections, id: \.title) { section in
                title(section.title)
                ForEach(section.lines, id: \.self) { Text("• \($0)").type(.body) }
            }
            muted("Kayıtlardan kendiliğinden hazırlandı; tıbbi değerlendirme değildir. Raporlar, belgeler ve seçilmeyen notlar eklenmedi. Tek sayfa çıktı için web ekranını kullanın.")
            ShareLink(item: summary.shareText) { Text("Metni paylaş") }.buttonStyle(SecondaryButtonStyle())
        }
        .card()
    }

    private func title(_ text: String) -> some View { Text(text).type(.bodyStrong).padding(.top, 4).accessibilityAddTraits(.isHeader) }
}
