import BakimCore
import Charts
import SwiftUI

/// Kendiliğinden ilerleyen yaş: iOS, uygulama çalışmasa da saniyeleri sayar.
private struct AgeText: View {
    let time: Date

    var body: some View {
        Text("\(Text(time, style: .relative)) önce")
            .environment(\.locale, Locale(identifier: "tr_TR"))
            .monospacedDigit()
            .lineLimit(1)
            .minimumScaleFactor(0.7)
    }
}

/// Son üç saatin birleşik noktaları. Eksen yazısı yoktur; şerit 70–180 mg/dL genel aralığıdır.
struct GlanceChart: View {
    let readings: [GlucoseReading]
    let stale: Bool

    var body: some View {
        let segments = chartSegments(readings.map(\.time))
        let end = readings.last?.time ?? .now, start = end.addingTimeInterval(Double(-LiveState.historyMinutes) * 60)
        let range = chartValueRange(readings.map(\.mgdl))
        Chart {
            RectangleMark(xStart: .value("Başlangıç", start), xEnd: .value("Bitiş", end),
                          yStart: .value("Alt", generalRange.lowerBound), yEnd: .value("Üst", generalRange.upperBound))
                .foregroundStyle(Palette.glucose.opacity(0.16))
            ForEach(Array(readings.enumerated()), id: \.offset) { index, reading in
                LineMark(x: .value("Saat", reading.time), y: .value("mg/dL", reading.mgdl), series: .value("Parça", segments[index]))
                    .lineStyle(StrokeStyle(lineWidth: 1))
                PointMark(x: .value("Saat", reading.time), y: .value("mg/dL", reading.mgdl))
                    .symbolSize(index == readings.count - 1 && !stale ? 40 : 7)
            }
            .foregroundStyle(Palette.glucose)
        }
        .chartXScale(domain: start...end.addingTimeInterval(240))
        .chartYScale(domain: range)
        .chartXAxis(.hidden)
        .chartYAxis(.hidden)
        .chartLegend(.hidden)
        .opacity(stale ? 0.45 : 1)
        .accessibilityHidden(true)
    }
}

/// Değer, yön, ölçüm saati ve yaşı. Eski değer büyük yazılmaz.
private struct ValueBlock: View {
    let glance: Glance
    var person: String?
    var size: CGFloat = 44

    var body: some View {
        VStack(alignment: .leading, spacing: 1) {
            if let person { Text(person).font(.caption.weight(.semibold)).foregroundStyle(.secondary) }
            switch glance {
            case .needsApp:
                Text("Bağlantı gerekli").font(.headline)
                Text("Bakım Günlüğü'nü açın").font(.caption)
            case .noData:
                Text("Veri yok").font(.headline)
            case .current(let r):
                HStack(spacing: 6) {
                    Text(short(r)).font(.system(size: size, weight: .semibold)).monospacedDigit().layoutPriority(1)
                    if let trend = r.trend { TrendArrow(trend: trend).font(.system(size: size * 0.45, weight: .bold)) }
                    // Sınır dışı değer geniştir; birim onu kısaltmasın.
                    if (40...400).contains(r.mgdl) { Text("mg/dL").font(.caption2).foregroundStyle(.secondary).fixedSize() }
                }
                Text("Ölçüm \(clock(r))").font(.caption)
                AgeText(time: r.time).font(.caption).foregroundStyle(.secondary)
            case .stale(let r):
                Text("Güncel değil").font(.headline)
                Text("Son: \(short(r)) mg/dL, \(clock(r))").font(.caption)
                AgeText(time: r.time).font(.caption).foregroundStyle(.secondary)
            }
        }
        .lineLimit(1)
        .minimumScaleFactor(0.6)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel([person, spoken(glance)].compactMap { $0 }.joined(separator: ", "))
    }
}

extension Glance {
    /// Grafiğin anlamı yalnız ölçüm varken vardır.
    fileprivate var hasReading: Bool {
        switch self {
        case .current, .stale: true
        case .needsApp, .noData: false
        }
    }

    fileprivate var isStale: Bool { if case .stale = self { true } else { false } }
}

/// Ana ekran ve StandBy, küçük boy.
struct SmallGlance: View {
    let glance: Glance
    let recent: [GlucoseReading]

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            ValueBlock(glance: glance, size: 38)
            if glance.hasReading, recent.count > 1 { GlanceChart(readings: recent, stale: glance.isStale) }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: glance.hasReading ? .topLeading : .leading)
    }
}

/// Ana ekran orta boy ve kilit ekranındaki canlı etkinlik.
struct WideGlance: View {
    let glance: Glance
    let recent: [GlucoseReading]
    var person: String?

    var body: some View {
        HStack(spacing: 14) {
            ValueBlock(glance: glance, person: person).frame(width: 156, alignment: .leading)
            if glance.hasReading, recent.count > 1 { GlanceChart(readings: recent, stale: glance.isStale) }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

extension LiveState {
    /// iOS `stale` dediyse veya saat geçtiyse eski sayılır.
    func glance(stale: Bool, now: Date = .now) -> Glance {
        stale || reading.isStale(now: now) ? .stale(reading) : .current(reading)
    }
}

/// Dynamic Island'ın solunda değer, sağında ölçüm saati; Apple Watch da bu ikisini gösterir.
struct CompactValue: View {
    let glance: Glance

    var body: some View {
        HStack(spacing: 2) {
            switch glance {
            case .current(let r):
                Text(short(r)).font(.system(size: 16, weight: .bold)).monospacedDigit()
                if let trend = r.trend { TrendArrow(trend: trend).font(.system(size: 11, weight: .heavy)) }
            case .needsApp, .noData, .stale:
                Text("—").font(.system(size: 16, weight: .bold))
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(spoken(glance))
    }
}

struct CompactClock: View {
    let glance: Glance

    var body: some View {
        switch glance {
        case .current(let r): Text(clock(r)).font(.system(size: 14)).monospacedDigit()
        case .stale(let r): Text(clock(r)).font(.system(size: 14)).monospacedDigit().foregroundStyle(.secondary)
        case .needsApp, .noData: EmptyView()
        }
    }
}

struct MinimalValue: View {
    let glance: Glance

    var body: some View {
        Group {
            if case .current(let r) = glance { Text(short(r)) } else { Text("—") }
        }
        .font(.system(size: 13, weight: .bold)).monospacedDigit().minimumScaleFactor(0.7).lineLimit(1)
        .accessibilityLabel(spoken(glance))
    }
}
