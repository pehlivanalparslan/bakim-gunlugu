import BakimCore
import SwiftUI

private func clock(_ reading: GlucoseReading) -> String { formatClock(reading.time) }

/// Dar alan için kısa değer. 40 altı ve 400 üstü sayı olarak yazılmaz.
private func short(_ reading: GlucoseReading) -> String {
    reading.mgdl < 40 ? "<40" : reading.mgdl > 400 ? ">400" : "\(reading.mgdl)"
}

private func spoken(_ glance: Glance) -> String {
    switch glance {
    case .needsApp: "Bakım Günlüğü'nü açıp kaynağa bağlanın"
    case .noData: "Şeker verisi yok"
    case .current(let r): [r.valueText, r.trend?.spoken, "saat \(clock(r))"].compactMap { $0 }.joined(separator: ", ")
    case .stale(let r): "Güncel değil. Son ölçüm \(r.valueText), saat \(clock(r))"
    }
}

/// Yön okları metin yerine simgeyle çizilir; kilit ekranında aynı kalınlıkta görünür.
private struct TrendArrow: View {
    let trend: GlucoseReading.Trend

    var body: some View {
        HStack(spacing: 0) { ForEach(Array(trend.symbols.enumerated()), id: \.offset) { Image(systemName: $1) } }
    }
}

struct CircularGlance: View {
    let glance: Glance

    var body: some View {
        VStack(spacing: 0) {
            switch glance {
            case .needsApp:
                Image(systemName: "link").font(.title2.bold())
            case .noData:
                Text("—").font(.title2.bold())
            case .current(let r):
                if let trend = r.trend { TrendArrow(trend: trend).font(.system(size: 12, weight: .heavy)) }
                Text(short(r)).font(.system(size: 21, weight: .bold)).monospacedDigit().minimumScaleFactor(0.6).lineLimit(1)
                Text(clock(r)).font(.system(size: 11))
            case .stale(let r):
                Text("—").font(.title3.bold())
                Text(clock(r)).font(.system(size: 11))
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(spoken(glance))
    }
}

struct RectangularGlance: View {
    let glance: Glance

    var body: some View {
        VStack(alignment: .leading, spacing: 1) {
            switch glance {
            case .needsApp:
                Text("Bağlantı gerekli").font(.headline)
                Text("Bakım Günlüğü'nü açın").font(.caption)
            case .noData:
                Text("Veri yok").font(.headline)
            case .current(let r):
                HStack(spacing: 6) {
                    // "<40" ve ">400" kısaltılırsa anlamı kaybolur; önce diğer parçalar küçülür.
                    Text(short(r)).font(.system(size: r.mgdl > 400 ? 24 : 30, weight: .bold)).monospacedDigit().layoutPriority(1)
                    if let trend = r.trend { TrendArrow(trend: trend).font(.system(size: 19, weight: .bold)) }
                    // ">400" ve çift okla birlikte sığmaz.
                    if r.mgdl <= 400 { Text("mg/dL").font(.caption) }
                }
                Text("Ölçüm \(clock(r))").font(.caption)
            case .stale(let r):
                Text("Güncel değil").font(.headline)
                Text("Son: \(short(r)) mg/dL, \(clock(r))").font(.caption)
            }
        }
        .lineLimit(1)
        .minimumScaleFactor(0.7)
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(spoken(glance))
    }
}

struct InlineGlance: View {
    let glance: Glance

    var body: some View {
        switch glance {
        case .needsApp: Text("Şeker: bağlantı gerekli")
        case .noData: Text("Şeker: veri yok")
        case .current(let r): Text("\(short(r)) \(r.trend?.arrow ?? "") · \(clock(r))").accessibilityLabel(spoken(glance))
        case .stale(let r): Text("Şeker güncel değil · \(clock(r))").accessibilityLabel(spoken(glance))
        }
    }
}
