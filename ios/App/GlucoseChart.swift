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
    /// 11 dakikadan uzun boşlukta yeni parça başlar; eksik veri çizgiyle doldurulmaz.
    var segment = 0
}

private func points(_ readings: [CareEvent]) -> [Point] {
    var segment = 0
    var previous = Date.distantPast
    return readings.compactMap { r in
        guard let value = r.value else { return nil }
        var point = Point(id: r.id, time: date(r.effectiveAt), value: value, sensor: r.type == "sensor")
        if point.sensor {
            if point.time.timeIntervalSince(previous) > 11 * 60 { segment += 1 }
            previous = point.time
            point.segment = segment
        }
        return point
    }
}

struct GlucoseChart: View {
    let readings: [CareEvent]
    let day: String
    @State private var selectedTime: Date?

    var body: some View {
        let data = points(readings)
        let start = date("\(day)T00:00:00+03:00")
        let selected = selectedTime.flatMap { t in
            data.min { abs($0.time.timeIntervalSince(t)) < abs($1.time.timeIntervalSince(t)) }
        }
        VStack(alignment: .leading) {
            Text("● Sensör (çizgi)   ◆ Parmak ucu   Birim: mg/dL").font(.caption).foregroundStyle(.secondary)
            Chart {
                ForEach(data.filter(\.sensor)) { p in
                    LineMark(x: .value("Saat", p.time), y: .value("mg/dL", p.value), series: .value("Parça", p.segment))
                        .foregroundStyle(sensorColor)
                        .accessibilityLabel("Sensör \(p.time.formatted(date: .omitted, time: .shortened))")
                        .accessibilityValue("\(p.value) mg/dL")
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
                AxisMarks(values: .stride(by: .hour, count: 6)) { _ in
                    AxisGridLine()
                    AxisValueLabel(format: Date.FormatStyle(timeZone: TimeZone(secondsFromGMT: 3 * 3600)!)
                        .hour(.twoDigits(amPM: .omitted)).locale(Locale(identifier: "tr_TR")))
                }
            }
            .chartXSelection(value: $selectedTime)
            .frame(height: 220)

            Group {
                if data.isEmpty {
                    Text("Bu gün için glukoz verisi yok.")
                } else if let selected {
                    Text("\(formatTime(ISO8601DateFormatter().string(from: selected.time))) · \(selected.value) mg/dL · \(selected.sensor ? "Sensör" : "Parmak ucu")")
                } else {
                    Text("Değer görmek için grafiğe dokunun. Çizgideki boşluk veri olmadığını gösterir.")
                }
            }
            .font(.caption).foregroundStyle(.secondary)
        }
    }
}
