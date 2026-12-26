import BakimCore
import Charts
import SwiftUI

/// Bir ekrana sığan süre; bütün gün sığdırılırsa 5 dakikalık noktalar birbirine girer.
private let visibleSeconds: TimeInterval = 4 * 3600

/// Günlük ve canlı ekranın ortak grafiği. Yana kayar ve en yeni ölçümde açılır.
struct GlucoseChart: View {
    struct Point: Identifiable {
        let id: String
        let time: Date
        let value: Int
        let text: String
        let sensor: Bool
        var segment = 0
    }

    /// Grafiğin altındaki şeritte öğün veya doz. Boş işaret, bilinmeyen ya da toplama katılmayan miktardır.
    struct LaneMark: Identifiable {
        enum Kind { case meal, bolus, microbolus }
        let id: String
        let time: Date
        let kind: Kind
        let label: String
        let filled: Bool
        /// Olası kopya, eşinin üstüne binmesin diye yana kaydırılır.
        let shifted: Bool
        let spoken: String
    }

    let title: String
    /// Grafiğe dokunulmadan önce sağ üstte yazan metin.
    let idle: String
    let points: [Point]
    /// nil: şerit yok.
    let lanes: [LaneMark]?
    let marksLatest: Bool
    let zone: TimeZone
    private let gaps: [Date]
    private let domain: ClosedRange<Date>
    private let hourMarks: [Date]
    /// Saatler, parmak ucu değerleri ve şeritteki miktarlar, işaret kimliğiyle.
    private let labels: [String: ChartLabel]
    @State private var selectedTime: Date?
    @State private var position: Date
    /// Görünen aralığa bütünüyle sığan yazılar.
    @State private var shown: Set<String>

    init(title: String, idle: String, points: [Point], lanes: [LaneMark]? = nil, marksLatest: Bool,
         start: Date, end: Date, zone: TimeZone) {
        self.title = title
        self.idle = idle
        self.lanes = lanes
        self.marksLatest = marksLatest
        self.zone = zone
        var joined = points.filter(\.sensor)
        for (index, segment) in chartSegments(joined.map(\.time)).enumerated() { joined[index].segment = segment }
        self.points = joined + points.filter { !$0.sensor }
        gaps = zip(joined, joined.dropFirst()).compactMap { a, b in
            let length = b.time.timeIntervalSince(a.time)
            return length > 45 * 60 ? a.time.addingTimeInterval(length / 2) : nil
        }
        // Kenardaki saat etiketi ve son nokta kesilmesin diye iki yanda pay bırakılır.
        let margin = ChartLabel.hourRoom + 60
        let span = start.addingTimeInterval(-margin)...max(end, start.addingTimeInterval(visibleSeconds)).addingTimeInterval(margin)
        domain = span
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = zone
        hourMarks = chartHours(span, calendar: calendar)
        let sticks = points.filter { !$0.sensor }.map {
            ChartLabel(id: $0.id, time: $0.time, text: "\($0.value)", trailing: true, domain: span)
        }
        let amounts = (lanes ?? []).filter { !$0.label.isEmpty }.map {
            ChartLabel(id: $0.id, time: $0.time, text: $0.label, trailing: $0.shifted, fixed: $0.shifted, domain: span)
        }
        labels = Dictionary((sticks + amounts + hourMarks.map(ChartLabel.init(hour:))).map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        let newest = span.upperBound.addingTimeInterval(-visibleSeconds)
        _position = State(initialValue: newest)
        _shown = State(initialValue: Self.fitting(labels, at: newest))
    }

    fileprivate static func fitting(_ labels: [String: ChartLabel], at position: Date) -> Set<String> {
        Set(labels.values.filter { $0.fits(from: position, to: position.addingTimeInterval(visibleSeconds)) }.map(\.id))
    }

    private var selected: Point? {
        guard let time = selectedTime else { return nil }
        let near = points.min { abs($0.time.timeIntervalSince(time)) < abs($1.time.timeIntervalSince(time)) }
        return near.flatMap { abs($0.time.timeIntervalSince(time)) <= 600 ? $0 : nil }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            ViewThatFits(in: .horizontal) {
                HStack(alignment: .firstTextBaseline) {
                    heading
                    Spacer(minLength: 12)
                    readout
                }
                VStack(alignment: .leading) {
                    heading
                    readout
                }
            }
            if points.isEmpty && (lanes ?? []).isEmpty {
                Text(tr("Bu aralıkta şeker verisi yok.")).type(.body).foregroundStyle(Palette.textMuted)
            } else {
                chart
                legend
                VStack(alignment: .leading, spacing: 2) {
                    Text(tr("70–180 mg/dL genel aralıktır, kişisel hedef değildir."))
                    Text(tr("Değer için dokunun, önceki saatler için kaydırın."))
                }
                .type(TypeStyle(size: 13)).foregroundStyle(Palette.textMuted)
            }
        }
    }

    private var heading: some View { Text(title).sectionTitle() }

    private var readout: some View {
        Text(selected.map { "\(formatClock($0.time, timeZone: zone)) · \($0.text)\($0.sensor ? "" : tr(" · Parmak ucu"))" } ?? idle)
            .type(.secondary).foregroundStyle(Palette.textMuted)
    }

    private var chart: some View {
        let scale = Scale(points.map(\.value), lanes: lanes != nil)
        return Chart {
            band(scale)
            ForEach(points.filter(\.sensor)) { sensorMarks($0) }
            ForEach(gaps, id: \.self) { gapMark($0, scale) }
            if marksLatest, let last = points.last(where: \.sensor) {
                PointMark(x: .value(tr("Saat"), last.time), y: .value("mg/dL", Double(last.value)))
                    .symbolSize(113).foregroundStyle(Palette.glucose).accessibilityHidden(true)
            }
            ForEach(points.filter { !$0.sensor }) { stickMark($0) }
            ForEach(lanes ?? []) { laneMark($0, scale) }
            if let selected {
                RuleMark(x: .value(tr("Seçili"), selected.time))
                    .lineStyle(StrokeStyle(lineWidth: 1.5)).foregroundStyle(Palette.text).accessibilityHidden(true)
                PointMark(x: .value(tr("Saat"), selected.time), y: .value("mg/dL", Double(selected.value)))
                    .symbolSize(95).foregroundStyle(Palette.text).accessibilityHidden(true)
            }
        }
        .chartXScale(domain: domain)
        .chartYScale(domain: scale.bottom...scale.high)
        .chartXAxis { hours }
        .chartYAxis { values(scale) }
        .chartScrollableAxes(.horizontal)
        .chartXVisibleDomain(length: visibleSeconds)
        .chartScrollPosition(x: $position)
        .chartXSelection(value: $selectedTime)
        .background { LabelTracker(labels: labels, position: $position, shown: $shown) }
        .frame(height: lanes == nil ? 214 : 296)
        .dynamicTypeSize(...DynamicTypeSize.xLarge)
        .onChange(of: domain.upperBound) { old, new in
            // En yeni ölçüme bakılıyorsa grafik yeni veriyle birlikte ilerler; geçmişe bakan kişi yerinde kalır.
            if old.timeIntervalSince(position) < visibleSeconds + 120 { position = new.addingTimeInterval(-visibleSeconds) }
        }
    }

    /// Değer ekseni ve altındaki şeritlerin aynı ölçekteki yerleri.
    private struct Scale {
        let low: Double
        let high: Double
        let meals: Double
        let doses: Double
        let bottom: Double
        let lanes: Bool

        init(_ values: [Int], lanes: Bool) {
            let range = chartValueRange(values)
            (low, high) = (Double(range.lowerBound), Double(range.upperBound))
            let point = (high - low) / 188
            meals = low - 30 * point
            doses = low - 64 * point
            bottom = lanes ? low - 82 * point : low
            self.lanes = lanes
        }
    }

    private func band(_ scale: Scale) -> some ChartContent {
        RectangleMark(xStart: .value(tr("Başlangıç"), domain.lowerBound), xEnd: .value(tr("Bitiş"), domain.upperBound),
                      yStart: .value(tr("Alt"), Double(generalRange.lowerBound)), yEnd: .value(tr("Üst"), Double(generalRange.upperBound)))
            .foregroundStyle(Palette.glucoseBand)
            .accessibilityHidden(true)
    }

    @ChartContentBuilder
    private func sensorMarks(_ point: Point) -> some ChartContent {
        LineMark(x: .value(tr("Saat"), point.time), y: .value("mg/dL", Double(point.value)), series: .value(tr("Parça"), point.segment))
            .lineStyle(StrokeStyle(lineWidth: 1.5, lineJoin: .round))
            .foregroundStyle(Palette.glucose)
            .accessibilityHidden(true)
        PointMark(x: .value(tr("Saat"), point.time), y: .value("mg/dL", Double(point.value)))
            .symbolSize(17)
            .foregroundStyle(Palette.glucose)
            .accessibilityLabel(tr("Sensör {0}", formatClock(point.time, timeZone: zone)))
            .accessibilityValue(point.text)
    }

    private func gapMark(_ time: Date, _ scale: Scale) -> some ChartContent {
        PointMark(x: .value(tr("Saat"), time), y: .value("mg/dL", 125.0))
            .symbolSize(0)
            .annotation(position: .overlay) { Text(tr("Veri yok")).type(.chartLabel).foregroundStyle(Palette.textMuted) }
            .accessibilityLabel(tr("Veri yok"))
    }

    private func stickMark(_ point: Point) -> some ChartContent {
        PointMark(x: .value(tr("Saat"), point.time), y: .value("mg/dL", Double(point.value)))
            .symbol { Diamond() }
            .annotation(position: side(point.id), spacing: 3) { amount(point.id) }
            .accessibilityLabel(tr("Parmak ucu {0}", formatClock(point.time, timeZone: zone)))
            .accessibilityValue(point.text)
    }

    private func laneMark(_ mark: LaneMark, _ scale: Scale) -> some ChartContent {
        PointMark(x: .value(tr("Saat"), mark.time), y: .value(tr("Şerit"), mark.kind == .meal ? scale.meals : scale.doses))
            .symbol { LaneSymbol(kind: mark.kind, filled: mark.filled) }
            .annotation(position: side(mark.id), spacing: 3) { amount(mark.id) }
            .offset(x: mark.shifted ? 9 : 0)
            .accessibilityLabel(mark.spoken)
    }

    private func side(_ id: String) -> AnnotationPosition { labels[id]?.trailing == true ? .trailing : .leading }

    private func amount(_ id: String) -> some View {
        Text(shown.contains(id) ? labels[id]?.text ?? "" : "").type(.chartLabelStrong).foregroundStyle(Palette.text)
    }

    private var hours: some AxisContent {
        AxisMarks(values: hourMarks) { mark in
            AxisGridLine().foregroundStyle(Palette.line)
            AxisValueLabel(anchor: .top) {
                // Kenarda kesilen "20:00", "00" diye okunur; ancak bütünüyle görünüyorsa yazılır.
                if let time = mark.as(Date.self), shown.contains(ChartLabel(hour: time).id) {
                    Text(formatClock(time, timeZone: zone)).type(.chartLabel).foregroundStyle(Palette.textMuted)
                }
            }
        }
    }

    private func values(_ scale: Scale) -> some AxisContent {
        let labels = [scale.high, Double(generalRange.upperBound), Double(generalRange.lowerBound)]
        let lines = [scale.high, scale.low] + (scale.lanes ? [scale.meals, scale.doses] : [])
        return AxisMarks(position: .leading, values: Array(Set(labels + lines))) { mark in
            let value = mark.as(Double.self) ?? 0
            if lines.contains(value) { AxisGridLine().foregroundStyle(Palette.line) }
            AxisValueLabel {
                if labels.contains(value) {
                    Text("\(Int(value))").type(.chartLabel).foregroundStyle(Palette.textMuted)
                } else if scale.lanes, value == scale.meals {
                    Image(systemName: "fork.knife").type(.chartLabel).foregroundStyle(Palette.meal).accessibilityLabel(tr("Öğün"))
                } else if scale.lanes, value == scale.doses {
                    Image(systemName: "drop").type(.chartLabel).foregroundStyle(Palette.insulin).accessibilityLabel(tr("İnsülin"))
                }
            }
        }
    }

    private var legend: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 14) { legendItems }
            VStack(alignment: .leading, spacing: 6) { legendItems }
        }
        .type(TypeStyle(size: 13))
        .foregroundStyle(Palette.textMuted)
    }

    @ViewBuilder
    private var legendItems: some View {
        HStack(spacing: 6) {
            HStack(spacing: 4) { ForEach(0..<3, id: \.self) { _ in Circle().fill(Palette.glucose).frame(width: 5, height: 5) } }
                .background { Rectangle().fill(Palette.glucose).frame(height: 1.5) }
            Text(tr("Sensör")).fixedSize()
        }
        if points.contains(where: { !$0.sensor }) {
            HStack(spacing: 6) {
                Diamond()
                Text(tr("Parmak ucu")).fixedSize()
            }
        }
        HStack(spacing: 6) {
            RoundedRectangle(cornerRadius: 3).fill(Palette.glucoseBand).strokeBorder(Palette.line).frame(width: 16, height: 12)
            Text("70–180 mg/dL").fixedSize()
        }
    }
}

/// Kaydırma konumunu grafiğin kendisi yerine bu boş görünüm izler; grafik yalnız yazılar değişince yeniden çizilir.
private struct LabelTracker: View {
    let labels: [String: ChartLabel]
    @Binding var position: Date
    @Binding var shown: Set<String>

    private var fitting: Set<String> { GlucoseChart.fitting(labels, at: position) }

    var body: some View {
        Color.clear
            .onChange(of: fitting, initial: true) { _, new in if new != shown { shown = new } }
            .accessibilityHidden(true)
    }
}

private struct Diamond: View {
    var body: some View {
        Rectangle().fill(Palette.surface).strokeBorder(Palette.text, lineWidth: 2)
            .frame(width: 10, height: 10)
            .rotationEffect(.degrees(45))
            .frame(width: 14, height: 14)
    }
}

private struct LaneSymbol: View {
    let kind: GlucoseChart.LaneMark.Kind
    let filled: Bool

    var body: some View {
        switch kind {
        case .meal:
            Circle().fill(filled ? Palette.meal : Palette.surface).strokeBorder(Palette.meal, lineWidth: 2)
                .frame(width: 12, height: 12)
        case .bolus:
            Capsule().fill(filled ? Palette.insulin : Palette.surface).strokeBorder(Palette.insulin, lineWidth: 2)
                .frame(width: 9, height: 19)
        case .microbolus:
            Circle().fill(filled ? Palette.insulin : Palette.surface).strokeBorder(Palette.insulin, lineWidth: 1.5)
                .frame(width: 7, height: 7)
        }
    }
}
