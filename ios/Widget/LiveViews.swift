import BakimCore
import Charts
import SwiftUI

/// Kendiliğinden ilerleyen yaş: iOS, uygulama çalışmasa da saniyeleri sayar.
private struct AgeText: View {
    let time: Date

    var body: some View {
        // Sayacı iOS ilerletir; metne çevrilemediği için cümlenin arasına konur.
        let around = tr("{0} önce", "|").split(separator: "|", omittingEmptySubsequences: false).map(String.init)
        Text("\(Text(verbatim: around[0]))\(Text(time, style: .relative))\(Text(verbatim: around[1]))")
            .environment(\.locale, Language.locale)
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
            RectangleMark(xStart: .value(tr("Başlangıç"), start), xEnd: .value(tr("Bitiş"), end),
                          yStart: .value(tr("Alt"), generalRange.lowerBound), yEnd: .value(tr("Üst"), generalRange.upperBound))
                .foregroundStyle(Palette.glucose.opacity(0.16))
            ForEach(Array(readings.enumerated()), id: \.offset) { index, reading in
                LineMark(x: .value(tr("Saat"), reading.time), y: .value("mg/dL", reading.mgdl), series: .value(tr("Parça"), segments[index]))
                    .lineStyle(StrokeStyle(lineWidth: 1))
                PointMark(x: .value(tr("Saat"), reading.time), y: .value("mg/dL", reading.mgdl))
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
    /// Loop'un IOB ve COB sayıları; eski ölçümün yanında yazılmaz.
    var loop: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 1) {
            if let person { Text(person).font(.caption.weight(.semibold)).foregroundStyle(.secondary) }
            switch glance {
            case .needsApp:
                Text(tr("Bağlantı gerekli")).font(.headline)
                Text(tr("Bakım Günlüğü'nü açın")).font(.caption)
            case .noData:
                Text(tr("Veri yok")).font(.headline)
            case .current(let r):
                HStack(spacing: 6) {
                    Text(short(r)).font(.system(size: size, weight: .semibold)).monospacedDigit().layoutPriority(1)
                    if let trend = r.trend { TrendArrow(trend: trend).font(.system(size: size * 0.45, weight: .bold)) }
                    // Sınır dışı değer geniştir; birim onu kısaltmasın.
                    if (40...400).contains(r.mgdl) { Text("mg/dL").font(.caption2).foregroundStyle(.secondary).fixedSize() }
                }
                if let loop {
                    AgeText(time: r.time).font(.caption)
                    Text(loop).font(.caption).foregroundStyle(.secondary)
                } else {
                    Text(tr("Ölçüm {0}", clock(r))).font(.caption)
                    AgeText(time: r.time).font(.caption).foregroundStyle(.secondary)
                }
            case .stale(let r):
                Text(tr("Güncel değil")).font(.headline)
                Text(tr("Son: {0} mg/dL, {1}", short(r), clock(r))).font(.caption)
                AgeText(time: r.time).font(.caption).foregroundStyle(.secondary)
            }
        }
        .lineLimit(1)
        .minimumScaleFactor(0.6)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel([person, spoken(glance), glance.isStale ? nil : loop].compactMap { $0 }.joined(separator: ", "))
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
    var loop: String?

    var body: some View {
        HStack(spacing: 14) {
            ValueBlock(glance: glance, person: person, loop: loop).frame(width: 156, alignment: .leading)
            if glance.hasReading, recent.count > 1 { GlanceChart(readings: recent, stale: glance.isStale) }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// Kilit ekranında grafik yerine uzaktan okunan değer.
struct LargeGlance: View {
    let glance: Glance
    var person: String?
    var loop: String?

    var body: some View {
        if case .current(let r) = glance {
            HStack(spacing: 12) {
                Text(short(r)).font(.system(size: 76, weight: .bold)).monospacedDigit().lineLimit(1).minimumScaleFactor(0.5).layoutPriority(1)
                if let trend = r.trend { TrendArrow(trend: trend).font(.system(size: 34, weight: .bold)) }
                Spacer(minLength: 0)
                VStack(alignment: .trailing, spacing: 2) {
                    if let person { Text(person).font(.caption.weight(.semibold)) }
                    AgeText(time: r.time).font(.caption).multilineTextAlignment(.trailing)
                    // Dar sütunda IOB ve COB ayrı satırdadır.
                    if let loop { Text(loop.replacingOccurrences(of: " · ", with: "\n")).font(.caption).foregroundStyle(.secondary).multilineTextAlignment(.trailing).lineLimit(2) }
                }
                .frame(maxWidth: 110, alignment: .trailing)
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel([person, spoken(glance), loop].compactMap { $0 }.joined(separator: ", "))
        } else {
            ValueBlock(glance: glance, person: person).frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}

/// Apple Watch'ın akıllı yığını ve CarPlay: küçük alanda önce değer.
struct SmallActivity: View {
    let glance: Glance
    var person: String?
    var loop: String?

    var body: some View {
        ValueBlock(glance: glance, person: person, size: 34, loop: loop)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(10)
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
