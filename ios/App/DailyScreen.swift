import BakimCore
import SwiftUI

struct DailyScreen: View {
    @State private var model = DayModel()
    @State private var filter = Filter.all
    @State private var open: Item?

    var body: some View {
        NavigationStack {
            Group {
                switch model.state {
                case .loading:
                    ProgressView("Yükleniyor…")
                case .failed:
                    ContentUnavailableView {
                        Label("Veri alınamadı", systemImage: "wifi.exclamationmark")
                    } description: {
                        Text("Bu, kayıt olmadığı anlamına gelmez. Arka ucun çalıştığını kontrol edin.")
                    } actions: {
                        Button("Yeniden dene") { model.retry() }
                        Button("Bugüne dön") { model.load("today") }
                    }
                case .loaded(let view):
                    day(view)
                }
            }
            .navigationTitle("Bakım Günlüğü")
        }
        .task { model.load("today") }
        .sheet(item: $open) { item in
            DetailSheet(item: item, events: loadedEvents) { await model.setSeparate($0, $1) }
        }
    }

    private var loadedEvents: [CareEvent] {
        if case .loaded(let view) = model.state { view.events } else { [] }
    }

    private func previousButton(_ view: DayView) -> some View {
        Button("‹ Önceki gün") { model.load(addDays(view.day, -1)) }
    }

    private func nextButton(_ view: DayView) -> some View {
        Button("Sonraki gün ›") {
            let next = addDays(view.day, 1)
            model.load(next == view.today ? "today" : next)
        }
        .disabled(view.day == view.today)
    }

    /// Sistem başlıkları İngilizce kuralla büyütür ("TEYITLI"); yazıldığı gibi gösterilir.
    private func header(_ title: String) -> some View { Text(title).textCase(nil) }

    private func day(_ view: DayView) -> some View {
        let isToday = view.day == view.today
        let readings = view.events.filter(\.isGlucose)
        let summary = view.summary
        let lastBolus = view.events.first { $0.id == summary.lastBolusId }
        let rows = toItems(view.events, filter)

        return List {
            Section {
                Text("Sentetik örnek veri. Örnek saat: \(formatDateTime(view.now)) (Türkiye). Tedavi önerisi vermez.")
                    .font(.footnote)
                Text((isToday ? "Bugün · " : "") + formatDay(view.day)).font(.headline)
                // Yazı büyüyünce kelimeler bölünmesin diye düğmeler alt alta geçer.
                ViewThatFits(in: .horizontal) {
                    HStack {
                        previousButton(view).fixedSize()
                        Spacer()
                        nextButton(view).fixedSize()
                    }
                    VStack(alignment: .leading) {
                        previousButton(view)
                        nextButton(view)
                    }
                }
                .buttonStyle(.bordered)
            }

            Section {
                if let last = readings.last, let value = last.value {
                    let age = ageMinutes(last.effectiveAt, now: view.now)
                    VStack(alignment: .leading) {
                        Text("\(value) mg/dL").font(.title.bold())
                        Text("\(last.type == "sensor" ? "Sensör" : "Parmak ucu") · \(formatTime(last.effectiveAt))")
                        Text(isToday ? formatAge(age) + (age > 15 ? " · Güncel değil" : "") : "Geçmiş ölçüm")
                        Text(last.source.name)
                    }
                    .font(.footnote)
                    .accessibilityElement(children: .combine)
                } else {
                    Text("Veri yok")
                }
            } header: {
                header(isToday ? "Son glukoz" : "Günün son glukozu")
            }

            Section {
                VStack(alignment: .leading, spacing: 2) {
                    Text(summary.total.map { formatUnits($0) } ?? "Veri yok").font(.title.bold())
                    if summary.total != nil {
                        Text((summary.gaps.isEmpty ? "Kaynaklarda bilinen eksik yok" : "Kısmi toplam")
                            + (isToday ? " · \(formatTime(view.now)) itibarıyla" : ""))
                    }
                    if summary.estimated == true {
                        Text("Toplamın bir kısmı gece yarısını aşan bazaldan süreye göre tahmin edildi")
                    }
                    Text("Bolus: \(formatUnits(summary.bolus))")
                    Text("Mikrobolus: \(summary.microbolus.map { formatUnits($0) } ?? "kayıt yok")")
                    Text("Bazal: \(formatUnits(summary.basal))")
                    if let lastBolus {
                        Text("Son teyitli bolus: \(formatTime(lastBolus.effectiveAt)), \(formatUnits(lastBolus.countedUnits)), \(lastBolus.source.name)")
                    }
                    ForEach(summary.gaps, id: \.code) { gap in
                        Label("Eksik: \(gapText(gap))", systemImage: "exclamationmark.triangle")
                    }
                }
                .font(.footnote)
                .accessibilityElement(children: .combine)
            } header: {
                header("Teyitli insülin")
            }

            Section {
                GlucoseChart(readings: readings, day: view.day).id(view.day)
            }

            Section {
                Picker("Kayıt türü", selection: $filter) {
                    ForEach(Filter.allCases, id: \.self) { Text($0.rawValue) }
                }
                .pickerStyle(.segmented)
                if rows.isEmpty {
                    Text("Bu gün ve filtre için kayıt yok. Kayıt olmaması, insülin verilmediği veya öğün yenmediği anlamına gelmez.")
                        .font(.footnote)
                }
                ForEach(rows) { item in
                    let row = item.row
                    Button {
                        open = item
                    } label: {
                        VStack(alignment: .leading) {
                            Text("\(row.time) · \(row.title)").font(.subheadline.bold())
                            Text(row.value)
                            if let status = row.status { Text(status).font(.footnote).foregroundStyle(.secondary) }
                            Text("Kaynak: \(row.source)").font(.footnote).foregroundStyle(.secondary)
                        }
                    }
                    .foregroundStyle(.primary)
                    .accessibilityLabel(row.spoken)
                    .accessibilityHint("Kayıt ayrıntılarını açar")
                }
            } header: {
                header("Zaman çizelgesi")
            }
        }
    }
}

private struct DetailSheet: View {
    let item: Item
    let events: [CareEvent]
    let setSeparate: (String, SeparateChoice) async -> Bool
    @Environment(\.dismiss) private var dismiss
    @State private var saving = false
    @State private var failed = false

    var body: some View {
        NavigationStack {
            List {
                ForEach(item.events) { event in
                    if let choice = separateChoice(event, in: events) { separateSection(event.id, choice) }
                    Section {
                        ForEach(Array(detailFields(event).enumerated()), id: \.offset) { _, field in
                            VStack(alignment: .leading) {
                                Text(field.label).font(.footnote).foregroundStyle(.secondary)
                                Text(field.value)
                            }
                            .accessibilityElement(children: .combine)
                        }
                    }
                }
            }
            .navigationTitle(item.row.title)
            .toolbar { Button("Kapat") { dismiss() } }
        }
    }

    private func separateSection(_ id: String, _ choice: SeparateChoice) -> some View {
        Section {
            Text(choice.text)
            Button(choice.button) {
                saving = true
                failed = false
                Task {
                    if await setSeparate(id, choice) { dismiss() } else { failed = true }
                    saving = false
                }
            }
            .disabled(saving)
            if failed {
                Label("İşlem tamamlanamadı. Kapatıp günü yenileyin ve kaydın durumunu kontrol edin.",
                      systemImage: "exclamationmark.triangle")
            }
        }
    }
}
