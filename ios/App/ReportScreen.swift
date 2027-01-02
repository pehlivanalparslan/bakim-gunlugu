import BakimCore
import Charts
import SwiftUI

/// Son 7, 14, 30 günün veya 3 ayın sensör raporu, öğün sonuçları, uykuya göre dağılım ve randevu özeti. Hesap yalnız arka uçtadır.
struct ReportScreen: View {
    let model: DayModel
    /// Sekme açıkken doğrudur; kapalıyken istek gönderilmez.
    let visible: Bool
    let openLive: () -> Void
    @State private var part = Part.glucose
    @State private var days = 14
    @State private var attempt = 0
    @State private var loaded: Loaded?
    @Environment(\.scenePhase) private var scenePhase

    private struct Loaded {
        enum Content {
            case glucose(Report), meals(MealOutcomes), insulin(Sensitivity), sleep(SleepReport), visit(VisitSummary), failed(String)
        }
        let part: Part
        let days: Int
        let content: Content
    }

    private enum Part { case glucose, meals, insulin, sleep, visit }

    /// Dönem, bağlantı veya görünürlük değişince rapor yeniden alınır.
    private struct LoadKey: Equatable {
        let part: Part
        let days: Int
        let attempt: Int
        let diary: String?
        let signedOut: Bool
        let visible: Bool
        let language: String
    }

    var body: some View {
        ZStack {
            if model.signedOut { DiarySignIn(model: model) }
            else if model.notConnected {
                NoDiary(title: tr("Rapor"), about: tr("Hedef aralıkta geçen süre, ortalama şeker ve öğün sonuçları burada görünür. Raporlar günlükteki kayıtlardan çıkar."), day: model, openLive: openLive)
            } else { page }
        }
        .task(id: LoadKey(part: shownPart, days: days, attempt: attempt, diary: model.who, signedOut: model.signedOut,
                          visible: visible && scenePhase == .active, language: Language.code)) {
            guard visible, scenePhase == .active, !model.signedOut, !model.notConnected else { return }
            let part = shownPart, period = days
            let content: Loaded.Content
            do {
                content = switch part {
                case .glucose: .glucose(try await model.request { try await $0.report(days: period) })
                case .meals: .meals(try await model.request { try await $0.meals(days: period) })
                case .insulin: .insulin(try await model.request { try await $0.sensitivity() })
                case .sleep: .sleep(try await model.request { try await $0.sleep(days: period) })
                case .visit: .visit(try await model.request { try await $0.visit(days: period) })
                }
            } catch {
                content = .failed((error as? DiaryError)?.message ?? "")
            }
            if !Task.isCancelled { loaded = Loaded(part: part, days: period, content: content) }
        }
        // Bağlantı değişince başka günlüğün raporu görünmez.
        .onChange(of: model.who) { loaded = nil }
    }

    /// Uyku ve randevu özeti yalnız günlük sahibine açıktır.
    private var parts: [(Part, String)] {
        [(.glucose, tr("Şeker")), (.meals, tr("Öğünler"))] + (model.may("dose", "history") ? [(.insulin, tr("İnsülin"))] : []) + (model.owner ? [(.sleep, tr("Uyku")), (.visit, tr("Randevu"))] : [])
    }

    private var shownPart: Part { parts.contains { $0.0 == part } ? part : .glucose }

    /// Üst bölümde özetlenen rapor; başka bölüm veya dönem seçiliyken nil.
    private var glucose: Report? {
        guard let loaded, loaded.days == days, loaded.part == shownPart, case .glucose(let report) = loaded.content else { return nil }
        return report
    }

    private var page: some View {
        Page(top: ReportHero<EmptyView>.top) {
            ReportHero(report: glucose) {
                Segments(label: tr("Rapor türü"), options: parts, selection: Binding { shownPart } set: { part = $0 })
                // Duyarlılık hep son 12 haftadan hesaplanır.
                if shownPart != .insulin { Segments(label: tr("Dönem"), options: reportPeriods, selection: $days) }
            }
        } content: {
            VStack(alignment: .leading, spacing: 12) {
                // Başka dönemin sonucu yeni başlık altında görünmez.
                if let loaded, loaded.days == days, loaded.part == shownPart {
                    switch loaded.content {
                    case .glucose(let report): ReportContent(report: report, model: model) { attempt += 1 }
                    case .meals(let outcomes): MealsReport(outcomes: outcomes, personal: model.personal)
                    case .insulin(let sensitivity): SensitivityReport(sensitivity: sensitivity, personal: model.personal)
                    case .sleep(let report): SleepContent(report: report, model: model) { attempt += 1 }
                    case .visit(let summary): VisitContent(summary: summary, personal: model.personal)
                    case .failed(let error):
                        Notice { WarningText(tr("Rapor alınamadı. {0}", error)) }
                        Button(tr("Yeniden dene")) {
                            self.loaded = nil
                            attempt += 1
                        }
                        .buttonStyle(SecondaryButtonStyle())
                    }
                } else {
                    ProgressView(tr("Yükleniyor…")).frame(maxWidth: .infinity).padding(.top, 60)
                }
            }
            .padding(.horizontal, 12)
            .padding(.top, 16)
        }
        .scrollDismissesKeyboard(.interactively)
    }
}

private struct ReportContent: View {
    let report: Report
    let model: DayModel
    let reload: () -> Void

    var body: some View {
        muted(tr("{0} – {1}. Ölçülen süre {2}, {3} günde veri var.{4}", formatDayMonth(report.from), formatDayMonth(report.to), formatPercent(report.coveragePercent), report.daysWithData, (model.personal ? "" : tr(" Örnek veri."))))
            .padding(.horizontal, 8)
        if report.coveragePercent < enoughCoverage, !report.bands.isEmpty {
            Notice { WarningText(tr("Bu dönemin yalnız bir kısmı ölçüldü. Yüzdeler ölçülen süreye göredir; ölçülmeyen süre hiçbir aralığa yazılmadı.")) }
        }
        ranges.card()
        advice.card()
        if !report.hours.isEmpty { HoursChart(hours: report.hours, target: report.target).card() }
        if !report.bands.isEmpty { DaysChart(daily: report.daily, goal: report.target.goalPercent).card() }
        if let average = report.averageMgDl { figures(average).card() }
        muted(tr("{0}. Parmak ucu ölçümleri rapora katılmaz.", report.sourcesText)).padding(.horizontal, 8)
    }

    private func muted(_ text: String) -> some View {
        Text(text).type(.secondary).foregroundStyle(Palette.textMuted)
    }

    private var ranges: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(tr("Aralıkların payı")).sectionTitle()
            if report.inRange != nil {
                bar
                VStack(spacing: 0) {
                    ForEach(report.bands.reversed(), id: \.code) { row($0) }
                }
            } else {
                Text(tr("Veri yok")).type(.question)
            }
            TargetForm(target: report.target, model: model, saved: reload)
        }
    }

    private var bar: some View {
        GeometryReader { space in
            let shown = report.bands.filter { $0.percent > 0 }
            let sum = shown.reduce(0) { $0 + $1.percent }
            let free = max(0, space.size.width - CGFloat(shown.count) * 5 + 2)
            HStack(spacing: 2) {
                // Küçük pay da görünsün diye her parça en az 3 puntodur.
                ForEach(shown, id: \.code) { band in
                    RoundedRectangle(cornerRadius: 4).fill(bandColor(band.code)).frame(width: 3 + free * CGFloat(band.percent / sum))
                }
            }
        }
        .frame(height: 28)
        .accessibilityHidden(true)
    }

    private func row(_ band: Band) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 10) {
            RoundedRectangle(cornerRadius: 3).fill(bandColor(band.code)).frame(width: 12, height: 12)
            VStack(alignment: .leading, spacing: 1) {
                Text(band.title).type(.bodyStrong)
                muted(tr("{0}, günde {1}", band.limits, perDay(band.percent)))
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            Text(formatPercent(band.percent)).type(.section)
        }
        .padding(.vertical, 8)
        .rowLine()
        .accessibilityElement(children: .combine)
    }

    private var advice: some View {
        VStack(alignment: .leading, spacing: 14) {
            VStack(alignment: .leading, spacing: 2) {
                Text(tr("Ne yapabilirsiniz?")).sectionTitle()
                muted(tr("Son {0} güne göre, önem sırasıyla.", report.adviceDays))
            }
            ForEach(Array(report.advice.enumerated()), id: \.offset) { _, advice in
                VStack(alignment: .leading, spacing: 4) {
                    Text(advice.title).type(.bodyStrong)
                    muted(advice.finding)
                    Text(advice.action).type(.body)
                }
                .padding(.leading, 16)
                .overlay(alignment: .leading) { Rectangle().fill(color(advice.kind)).frame(width: 4) }
                .accessibilityElement(children: .combine)
            }
            if report.advice.contains(where: { $0.kind == "LOW" || $0.kind == "HIGH" }) {
                muted(tr("Bir seferde tek ayarı, küçük bir adımla değiştirin ve sonucu en az 3 gün izleyin. Hastalık, egzersiz veya set sorunu gibi nedenleri siz ayırın."))
            }
        }
    }

    private func color(_ kind: String) -> Color {
        switch kind {
        case "LOW": Palette.rangeLow
        case "GOAL": Palette.glucose
        case "DATA": Palette.textMuted
        default: Palette.rangeHigh
        }
    }

    private func figures(_ average: Double) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            figure(tr("Ortalama şeker"), "\(Int(average.rounded())) mg/dL")
            if let deviation = report.deviationMgDl { figure(tr("Standart sapma"), "\(Int(deviation.rounded())) mg/dL") }
            if let variation = report.variationPercent { figure(tr("Değişkenlik (en çok %36)"), formatPercent(variation)) }
            figure(tr("Tahmini A1c"), report.estimatedA1cPercent.map(formatPercent) ?? tr("Yeterli veri yok"))
            if let low = report.lowEpisodes, let high = report.highEpisodes {
                figure(tr("Düşük dönem"), tr("{0} kez", low))
                figure(tr("Yüksek dönem"), tr("{0} kez", high))
                muted(tr("En az 15 dakika hedefin altında veya üstünde kalınan her dönem bir kez sayılır."))
            }
            muted(tr("Tahmini A1c en az 14 günün %70'i ölçülünce hesaplanır; laboratuvar sonucunun yerini tutmaz."))
        }
    }

    private func figure(_ label: String, _ value: String) -> some View {
        VStack(alignment: .leading, spacing: 1) {
            muted(label)
            Text(value).type(.section)
        }
        .accessibilityElement(children: .combine)
    }
}

private struct TargetForm: View {
    let target: Target
    let model: DayModel
    let saved: () -> Void
    @State private var open = false
    @State private var low = ""
    @State private var high = ""
    @State private var goal = ""
    @State private var busy = false
    @State private var error: String?
    @FocusState private var focus: Field?

    private enum Field { case low, high, goal }

    var body: some View {
        if open {
            VStack(alignment: .leading, spacing: 12) {
                field(tr("Alt sınır (mg/dL)"), $low, .low)
                field(tr("Üst sınır (mg/dL)"), $high, .high)
                field(tr("En az süre (%)"), $goal, .goal)
                Text(tr("Çoğu yetişkin için yaygın hedef 70–180 mg/dL aralığında en az %70'tir. Gebelikte ve ileri yaşta farklıdır."))
                    .type(.secondary).foregroundStyle(Palette.textMuted)
                if let error { Notice { WarningText(error) } }
                Button(tr("Hedefi kaydet")) { save() }.buttonStyle(PrimaryButtonStyle())
                Button(tr("Vazgeç")) { open = false }.buttonStyle(SecondaryButtonStyle())
            }
            .disabled(busy)
            .padding(.top, 8)
        } else if model.may("settings") {
            Button(tr("Hedefi değiştir")) {
                (low, high, goal) = (String(target.lowMgDl), String(target.highMgDl), String(target.goalPercent))
                error = nil
                open = true
            }
            .buttonStyle(SecondaryButtonStyle())
        }
    }

    private func field(_ label: String, _ text: Binding<String>, _ field: Field) -> some View {
        InputField(label: label, focused: focus == field) {
            TextField(label, text: text, prompt: Text(verbatim: "")).keyboardType(.numberPad).focused($focus, equals: field)
                .accessibilityLabel(label)
        }
    }

    private func save() {
        guard let low = Int(self.low), let high = Int(self.high), let goal = Int(self.goal) else {
            error = tr("Üç alana da tam sayı yazın.")
            return
        }
        focus = nil
        busy = true
        error = nil
        Task {
            do {
                try await model.request { try await $0.saveTarget(Target(lowMgDl: low, highMgDl: high, goalPercent: goal)) }
                open = false
                model.targetChanged()
                saved()
            } catch { self.error = (error as? DiaryError)?.message }
            busy = false
        }
    }
}

/// Saat saat tipik değer ve yayılım. Ölçümü olmayan saatte çizgi kesilir.
private struct HoursChart: View {
    let hours: [HourBand]
    let target: Target
    @State private var selected: Double?

    private var picked: HourBand? {
        selected.flatMap { at in hours.min { abs(middle($0) - at) < abs(middle($1) - at) } }
    }

    private func middle(_ hour: HourBand) -> Double { Double(hour.hour) + 0.5 }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(tr("Günün saatlerine göre")).sectionTitle()
            chart
            Text(picked.map(hourText) ?? tr("Çizgi tipik (ortanca) değer; koyu alan sürenin yarısı, açık alan yüzde 80'i. Değer için dokunun."))
                .type(.secondary).foregroundStyle(Palette.textMuted)
        }
    }

    private var chart: some View {
        let low = Double(min(50, hours.map(\.p10).min() ?? 50)), high = Double(max(250, hours.map(\.p90).max() ?? 250))
        return Chart {
            RectangleMark(xStart: .value(tr("Başlangıç"), 0.0), xEnd: .value(tr("Bitiş"), 24.0),
                          yStart: .value(tr("Alt"), Double(target.lowMgDl)), yEnd: .value(tr("Üst"), Double(target.highMgDl)))
                .foregroundStyle(Palette.glucoseBand)
                .accessibilityHidden(true)
            ForEach(Array(hourRuns(hours).enumerated()), id: \.offset) { index, run in
                ForEach(run, id: \.hour) { marks($0, index, alone: run.count == 1) }
            }
            if let picked {
                RuleMark(x: .value(tr("Seçili"), middle(picked)))
                    .lineStyle(StrokeStyle(lineWidth: 1.5)).foregroundStyle(Palette.text).accessibilityHidden(true)
            }
        }
        .chartXScale(domain: 0.0...24.0)
        .chartYScale(domain: low...high)
        .chartXAxis {
            AxisMarks(values: [0.0, 6.0, 12.0, 18.0, 24.0]) { mark in
                AxisGridLine().foregroundStyle(Palette.line)
                AxisValueLabel(anchor: anchor(mark.as(Double.self) ?? 0)) {
                    Text(String(format: "%02d:00", Int(mark.as(Double.self) ?? 0))).type(.chartLabel).foregroundStyle(Palette.textMuted)
                }
            }
        }
        .chartYAxis {
            AxisMarks(position: .leading, values: Array(Set([Double(target.lowMgDl), Double(target.highMgDl), 250.0]))) { mark in
                AxisGridLine().foregroundStyle(Palette.line)
                AxisValueLabel {
                    Text("\(Int(mark.as(Double.self) ?? 0))").type(.chartLabel).foregroundStyle(Palette.textMuted)
                }
            }
        }
        .chartXSelection(value: $selected)
        .frame(height: 220)
        .dynamicTypeSize(...DynamicTypeSize.xLarge)
    }

    /// Kenardaki saatler grafiğin dışına taşmaz.
    private func anchor(_ hour: Double) -> UnitPoint { hour == 0 ? .topLeading : hour == 24 ? .topTrailing : .top }

    @ChartContentBuilder
    private func marks(_ hour: HourBand, _ run: Int, alone: Bool) -> some ChartContent {
        AreaMark(x: .value(tr("Saat"), middle(hour)), yStart: .value(tr("Alt"), hour.p10), yEnd: .value(tr("Üst"), hour.p90), series: .value(tr("Alan"), tr("geniş {0}", run)))
            .foregroundStyle(Palette.glucose.opacity(0.14))
            .accessibilityHidden(true)
        AreaMark(x: .value(tr("Saat"), middle(hour)), yStart: .value(tr("Alt"), hour.p25), yEnd: .value(tr("Üst"), hour.p75), series: .value(tr("Alan"), "dar \(run)"))
            .foregroundStyle(Palette.glucose.opacity(0.3))
            .accessibilityHidden(true)
        LineMark(x: .value(tr("Saat"), middle(hour)), y: .value("mg/dL", hour.median), series: .value(tr("Çizgi"), run))
            .lineStyle(StrokeStyle(lineWidth: 2, lineCap: .round, lineJoin: .round))
            .foregroundStyle(Palette.glucose)
            .accessibilityHidden(true)
        // Tek saatlik parça nokta olarak görünür; ekran okuyucu her saati buradan okur.
        PointMark(x: .value(tr("Saat"), middle(hour)), y: .value("mg/dL", hour.median))
            .symbolSize(alone ? 50 : 1)
            .foregroundStyle(Palette.glucose)
            .accessibilityLabel(hourText(hour))
            .accessibilityValue("")
    }
}

/// Her gün bir sütun; ölçülmeyen gün boş kalır, yarıdan az ölçülen gün soluk çizilir.
private struct DaysChart: View {
    let daily: [ReportDay]
    let goal: Int
    @State private var selected: Double?

    private var picked: ReportDay? {
        selected.map { daily[min(max(Int($0), 0), daily.count - 1)] }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(tr("Gün gün hedef aralıkta geçen süre")).sectionTitle()
            chart
            HStack {
                Text(formatDayMonth(daily.first?.day ?? ""))
                Spacer()
                Text(formatDayMonth(daily.last?.day ?? ""))
            }
            .type(.chartLabel).foregroundStyle(Palette.textMuted)
            Text(picked.map(dayText) ?? tr("Kesikli çizgi hedefiniz (%{0}). Soluk günlerin yarısından azı ölçüldü. Değer için dokunun.", goal))
                .type(.secondary).foregroundStyle(Palette.textMuted)
        }
    }

    private var chart: some View {
        let gap = daily.count > 40 ? 0.15 : 0.1
        return Chart {
            ForEach(Array(daily.enumerated()), id: \.offset) { index, day in
                if let percent = day.inRangePercent {
                    RectangleMark(xStart: .value(tr("Başlangıç"), Double(index) + gap), xEnd: .value(tr("Bitiş"), Double(index + 1) - gap),
                                  yStart: .value(tr("Alt"), 0.0), yEnd: .value(tr("Aralıkta"), percent))
                        .foregroundStyle(Palette.glucose.opacity(day.measuredMinutes < 720 ? 0.4 : 1))
                        .accessibilityLabel(dayText(day))
                        .accessibilityValue("")
                }
            }
            RuleMark(y: .value(tr("Hedef"), Double(goal)))
                .lineStyle(StrokeStyle(lineWidth: 1.5, dash: [6, 4])).foregroundStyle(Palette.textMuted).accessibilityHidden(true)
        }
        .chartXScale(domain: 0.0...Double(max(daily.count, 1)))
        .chartYScale(domain: 0.0...100.0)
        .chartXAxis(.hidden)
        .chartYAxis {
            AxisMarks(position: .leading, values: [0.0, 50.0, 100.0]) { mark in
                AxisGridLine().foregroundStyle(Palette.line)
                AxisValueLabel {
                    Text(tr("%{0}", Int(mark.as(Double.self) ?? 0))).type(.chartLabel).foregroundStyle(Palette.textMuted)
                }
            }
        }
        .chartXSelection(value: $selected)
        .frame(height: 150)
        .dynamicTypeSize(...DynamicTypeSize.xLarge)
    }
}
