import BakimCore
import Charts
import SwiftUI

private let sensorColor = Color(red: 0x2a / 255, green: 0x78 / 255, blue: 0xd6 / 255)
private let stickColor = Color(red: 0xeb / 255, green: 0x68 / 255, blue: 0x34 / 255)

private struct Point: Identifiable {
    let id: String
    let time: Date
    let value: Int
    let sensor: Bool
    var segment = 0
}

private func points(_ readings: [CareEvent]) -> [Point] {
    var points = readings.compactMap { r in
        r.value.map { Point(id: r.id, time: date(r.effectiveAt), value: $0, sensor: r.type == "sensor") }
    }
    let sensor = points.indices.filter { points[$0].sensor }
    for (index, segment) in zip(sensor, chartSegments(sensor.map { points[$0].time })) { points[index].segment = segment }
    return points
}

/// Birleştirilmiş sensör noktaları. Günlük ve canlı grafik aynı görünür.
struct SensorMarks: ChartContent {
    let time: Date
    let value: Int
    let segment: Int
    let valueText: String

    var body: some ChartContent {
        LineMark(x: .value("Saat", time), y: .value("mg/dL", value), series: .value("Parça", segment))
            .lineStyle(StrokeStyle(lineWidth: 1.5, lineJoin: .round))
            .foregroundStyle(sensorColor)
            .accessibilityHidden(true)
        PointMark(x: .value("Saat", time), y: .value("mg/dL", value))
            .symbolSize(13)
            .foregroundStyle(sensorColor)
            .accessibilityLabel("Sensör \(formatClock(time))")
            .accessibilityValue(valueText)
    }
}

/// Bir ekrana sığan süre; bütün gün sığdırılırsa 5 dakikalık noktalar birbirine girer.
let visibleChartSeconds: TimeInterval = 4 * 3600

struct GlucoseChart: View {
    let readings: [CareEvent]
    let day: String
    @State private var selectedTime: Date?
    @State private var position: Date

    /// Grafik en yeni ölçümde açılır.
    init(readings: [CareEvent], day: String) {
        self.readings = readings
        self.day = day
        let start = date("\(day)T00:00:00+03:00")
        let newest = readings.last.map { date($0.effectiveAt).addingTimeInterval(600) } ?? start
        _position = State(initialValue: max(start, newest.addingTimeInterval(-visibleChartSeconds)))
    }

    var body: some View {
        let data = points(readings)
        let start = date("\(day)T00:00:00+03:00")
        let selected = selectedTime.flatMap { t in
            data.min { abs($0.time.timeIntervalSince(t)) < abs($1.time.timeIntervalSince(t)) }
        }
        VStack(alignment: .leading) {
            Text("● Sensör   ◆ Parmak ucu   Birim: mg/dL").font(.caption).foregroundStyle(.secondary)
            Chart {
                ForEach(data.filter(\.sensor)) { p in
                    SensorMarks(time: p.time, value: p.value, segment: p.segment, valueText: "\(p.value) mg/dL")
                }
                ForEach(data.filter { !$0.sensor }) { p in
                    PointMark(x: .value("Saat", p.time), y: .value("mg/dL", p.value))
                        .symbol(.diamond).symbolSize(90).foregroundStyle(stickColor)
                        .accessibilityLabel("Parmak ucu")
                        .accessibilityValue("\(p.value) mg/dL")
                }
                if let selected {
                    RuleMark(x: .value("Seçili", selected.time)).foregroundStyle(.secondary)
                }
            }
            .chartXScale(domain: start...start.addingTimeInterval(86_400))
            .chartXAxis {
                AxisMarks(values: .stride(by: .hour)) { _ in
                    AxisGridLine()
                    AxisValueLabel(format: Date.FormatStyle(timeZone: TimeZone(secondsFromGMT: 3 * 3600)!)
                        .hour(.twoDigits(amPM: .omitted)).locale(Locale(identifier: "tr_TR")))
                }
            }
            .chartScrollableAxes(.horizontal)
            .chartXVisibleDomain(length: visibleChartSeconds)
            .chartScrollPosition(x: $position)
            .chartXSelection(value: $selectedTime)
            .frame(height: 220)

            Group {
                if data.isEmpty {
                    Text("Bu gün için glukoz verisi yok.")
                } else if let selected {
                    Text("\(formatTime(ISO8601DateFormatter().string(from: selected.time))) · \(selected.value) mg/dL · \(selected.sensor ? "Sensör" : "Parmak ucu")")
                } else {
                    Text("Değer görmek için grafiğe dokunun, önceki saatler için kaydırın. Çizgideki boşluk veri olmadığını gösterir.")
                }
            }
            .font(.caption).foregroundStyle(.secondary)
        }
    }
}
