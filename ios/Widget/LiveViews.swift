import BakimCore
import Charts
import SwiftUI
import WidgetKit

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

/// Son üç saatin birleşik noktaları. Eksen yazısı yoktur; şerit kişinin, yoksa genel aralıktır.
struct GlanceChart: View {
    let readings: [GlucoseReading]
    let stale: Bool

    var body: some View {
        let segments = chartSegments(readings.map(\.time))
        let end = readings.last?.time ?? .now, start = end.addingTimeInterval(Double(-LiveState.historyMinutes) * 60)
        let limits = GlucoseLimits.current
        Chart {
            RectangleMark(xStart: .value(tr("Başlangıç"), start), xEnd: .value(tr("Bitiş"), end),
                          yStart: .value(tr("Alt"), limits.low), yEnd: .value(tr("Üst"), limits.high))
                .foregroundStyle(Palette.glucose.opacity(0.16))
            ForEach(Array(readings.enumerated()), id: \.offset) { index, reading in
                LineMark(x: .value(tr("Saat"), reading.time), y: .value("mg/dL", min(reading.mgdl, chartScale.upperBound)), series: .value(tr("Parça"), segments[index]))
                    .lineStyle(StrokeStyle(lineWidth: 1))
                PointMark(x: .value(tr("Saat"), reading.time), y: .value("mg/dL", min(reading.mgdl, chartScale.upperBound)))
                    .symbolSize(index == readings.count - 1 && !stale ? 40 : limits.level(reading.mgdl) == .inRange ? 7 : 16)
            }
            .foregroundStyle(Palette.glucose)
        }
        .chartXScale(domain: start...end.addingTimeInterval(240))
        .chartYScale(domain: chartScale)
        .chartXAxis(.hidden)
        .chartYAxis(.hidden)
        .chartLegend(.hidden)
        .opacity(stale ? 0.45 : 1)
        .accessibilityHidden(true)
    }
}

/// Son üç saatin seçili görünümdeki resmi; canlı ekranın üst bölümüyle aynı çizimdir.
struct GlancePicture: View {
    let readings: [GlucoseReading]
    let stale: Bool
    /// Ana ekrandaki küçük boy.
    let small: Bool
    @Environment(\.widgetRenderingMode) private var mode

    private var end: Date { readings.last?.time ?? .now }
    private var points: [CurvePoint] { liveCurve(readings, hours: Double(LiveState.historyMinutes) / 60, now: end) }
    private var limits: GlucoseLimits { .current }

    var body: some View {
        // iOS'un tek renge boyadığı görünümde dolu zemin eğriyi örter; orada çizgi grafik kalır.
        if mode != .fullColor { GlanceChart(readings: readings, stale: stale) } else {
            picture.opacity(stale ? 0.45 : 1).accessibilityHidden(true)
        }
    }

    @ViewBuilder
    private var picture: some View {
        switch Design.current {
        case .ufuk:
            let terrain = Terrain(points: points.map { CurvePoint(x: $0.x * 0.94, value: $0.value, segment: $0.segment) }, lineWidth: 2.5, marksLatest: !stale, limits: limits)
            // Küçük boyda manzara kenarlara kadar uzanır.
            if small { terrain.padding(.horizontal, -16).padding(.bottom, -16) } else { terrain.clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous)) }
        case .kadran:
            if small {
                DotCurve(points: points, dot: 1.3, marksLatest: !stale, limits: limits)
            } else {
                Dial(points: dialCurve(readings, now: end), lineWidth: 4, marksLatest: !stale, limits: limits).frame(maxWidth: .infinity, alignment: .trailing)
            }
        case .damla:
            DotCurve(points: points, dot: 1.4, marksLatest: !stale, limits: limits)
        }
    }
}

/// Değer, yön, ölçüm saati ve yaşı. Eski değer büyük yazılmaz.
private struct ValueBlock: View {
    let glance: Glance
    var person: String?
    var size: CGFloat = 44
    /// Loop'un IOB ve COB sayıları; eski ölçümün yanında yazılmaz.
    var loop: String?
    /// Zemin yokken soluk renk okunmaz.
    var muted = true

    private var quiet: AnyShapeStyle { muted ? AnyShapeStyle(Palette.onSkyMuted) : AnyShapeStyle(.primary) }

    var body: some View {
        VStack(alignment: .leading, spacing: 1) {
            if let person { Text(person).font(.text(12, .semibold)).foregroundStyle(quiet) }
            switch glance {
            case .needsApp:
                Text(tr("Bağlantı gerekli")).font(.text(17, .semibold))
                Text(tr("Bakım Günlüğü'nü açın")).font(.text(12))
            case .noData:
                Text(tr("Veri yok")).font(.text(17, .semibold))
            case .current(let r):
                HStack(spacing: 6) {
                    Text(short(r)).font(.number(size)).layoutPriority(1)
                    if let trend = r.trend { TrendArrow(trend: trend).font(.system(size: size * 0.45, weight: .bold)) }
                    // Sınır dışı değer geniştir; birim onu kısaltmasın.
                    if (40...400).contains(r.mgdl) { Text("mg/dL").font(.text(11)).foregroundStyle(quiet).fixedSize() }
                }
                if let loop {
                    AgeText(time: r.time).font(.text(12))
                    Text(loop).font(.text(12)).foregroundStyle(quiet)
                } else {
                    Text(tr("Ölçüm {0}", clock(r))).font(.text(12))
                    AgeText(time: r.time).font(.text(12)).foregroundStyle(quiet)
                }
            case .stale(let r):
                Text(tr("Güncel değil")).font(.text(17, .semibold))
                Text(tr("Son: {0} mg/dL, {1}", short(r), clock(r))).font(.text(12))
                AgeText(time: r.time).font(.text(12)).foregroundStyle(quiet)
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
    /// CarPlay ve StandBy zemini kaldırır: uzaktan okunan değer kalır, grafik çizilmez.
    var bare = false

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            ValueBlock(glance: glance, size: bare ? 52 : 38, muted: !bare)
            if !bare, glance.hasReading, recent.count > 1 { GlancePicture(readings: recent, stale: glance.isStale, small: true) }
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
            if glance.hasReading, recent.count > 1 { GlancePicture(readings: recent, stale: glance.isStale, small: false) }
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
                Text(short(r)).font(.number(76)).lineLimit(1).minimumScaleFactor(0.5).layoutPriority(1)
                if let trend = r.trend { TrendArrow(trend: trend).font(.system(size: 34, weight: .bold)) }
                Spacer(minLength: 0)
                VStack(alignment: .trailing, spacing: 2) {
                    if let person { Text(person).font(.text(12, .semibold)) }
                    AgeText(time: r.time).font(.text(12)).multilineTextAlignment(.trailing)
                    // Dar sütunda IOB ve COB ayrı satırdadır.
                    if let loop { Text(loop.replacingOccurrences(of: " · ", with: "\n")).font(.text(12)).foregroundStyle(Palette.onSkyMuted).multilineTextAlignment(.trailing).lineLimit(2) }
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

/// Apple Watch'ın akıllı yığını ve CarPlay: sürerken bir bakışta okunsun diye yalnız değer, yönü, saati ve yaşı.
struct SmallActivity: View {
    let glance: Glance
    var person: String?
    /// Kişi bu ekranlarda göstermeyi açmadı.
    var hidden = false

    var body: some View {
        Group {
            if hidden {
                VStack(alignment: .leading, spacing: 1) {
                    Text(tr("Canlı şeker")).font(.text(17, .semibold))
                    Text(tr("Değer gizli")).font(.text(12)).foregroundStyle(Palette.onSkyMuted)
                }
                .accessibilityElement(children: .combine)
            } else {
                ValueBlock(glance: glance, person: person, size: 34)
            }
        }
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
                Text(short(r)).font(.text(16, .bold))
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
        case .current(let r): Text(clock(r)).font(.text(14))
        case .stale(let r): Text(clock(r)).font(.text(14)).foregroundStyle(.secondary)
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
