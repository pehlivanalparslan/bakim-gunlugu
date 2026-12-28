import BakimCore
import Charts
import SwiftUI
import UIKit

/// Başucu ekranı: siyah zemin, uzaktan okunan değer, son 3 saat. Açık kaldığı sürece telefon uyumaz.
struct NightScreen: View {
    let model: LiveModel
    @State private var dim = false
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var scenePhase

    private struct Awake: Equatable { let dim: Bool; let active: Bool }

    var body: some View {
        TimelineView(.periodic(from: .now, by: 15)) { context in
            ScrollView {
                content(context.date)
                    .frame(maxWidth: 900, alignment: .leading)
                    .frame(maxWidth: .infinity)
                    .padding(24)
                    .offset(shift(context.date))
            }
        }
        .background(Color.black.ignoresSafeArea())
        // Telefon açık temada olsa da renklerin koyu karşılığı kullanılır.
        .environment(\.colorScheme, .dark)
        .statusBarHidden()
        .persistentSystemOverlays(.hidden)
        .onAppear { ScreenLight.keep(awake: true, dim: dim) }
        .onChange(of: Awake(dim: dim, active: scenePhase == .active)) { _, next in
            // Başka uygulamaya geçilince telefon kısık kalmasın.
            ScreenLight.keep(awake: next.active, dim: next.active && next.dim)
        }
        .onDisappear { ScreenLight.keep(awake: false, dim: false) }
    }

    /// Parlak rakam hep aynı yerde durup iz bırakmasın.
    private func shift(_ now: Date) -> CGSize {
        let step = Int(now.timeIntervalSince1970 / 300) % 4
        return CGSize(width: step % 2 * 6, height: step / 2 * 6)
    }

    private func content(_ now: Date) -> some View {
        VStack(alignment: .leading, spacing: 20) {
            Text([formatClock(now), model.person].compactMap { $0 }.joined(separator: " · ")).type(.title).foregroundStyle(Palette.textMuted)
            if let last = model.readings.last {
                let stale = last.isStale(now: now)
                let passed = formatAge(last.ageMinutes(now: now))
                if stale {
                    // Uzaktan bakan kişi eski değeri şimdiki sanmasın.
                    Text(tr("Güncel değil")).font(.text(72, .semibold)).lineLimit(1).minimumScaleFactor(0.2)
                    Text("\(lastReadingText(last)) · \(passed)").type(.title)
                    Text(staleText(last, now: now)).type(.section).foregroundStyle(Palette.noticeText)
                } else {
                    NightValue(reading: last)
                    Text("\(passed) · \(tr("Ölçüm {0}", formatClock(last.time)))").type(.title)
                }
            } else {
                Text(model.loaded || model.error != nil ? tr("Veri yok") : tr("Yükleniyor…")).type(.question)
            }
            if let error = model.error, let login = model.login {
                Text(error.text(login.vendor)).type(.section).foregroundStyle(Palette.noticeText)
            }
            NightChart(readings: model.readings, now: now)
            Text(tr("Bu ekran alarm vermez; sensörün kendi uygulamasını açık tutun.")).type(.secondary).foregroundStyle(Palette.textMuted)
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 12) { buttons }
                VStack(spacing: 12) { buttons }
            }
        }
        .foregroundStyle(Palette.text)
    }

    @ViewBuilder
    private var buttons: some View {
        Button { dim.toggle() } label: {
            HStack(spacing: 8) {
                if dim { Image(systemName: "checkmark").accessibilityHidden(true) }
                Text(tr("Loş"))
            }
        }
        .buttonStyle(NightButtonStyle(on: dim))
        .accessibilityAddTraits(dim ? .isSelected : [])
        Button(tr("Kapat")) { dismiss() }.buttonStyle(NightButtonStyle(on: false))
    }
}

/// Ekranın uyumaması ve "Loş" parlaklığı. Kapanınca önceki parlaklık geri gelir.
@MainActor
private enum ScreenLight {
    /// 0 ekranı neredeyse söndürür.
    private static let dimmed: CGFloat = 0.02
    private static var before: CGFloat?

    static func keep(awake: Bool, dim: Bool) {
        UIApplication.shared.isIdleTimerDisabled = awake
        guard let screen = UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene }).first?.screen else { return }
        if dim {
            if before == nil { before = screen.brightness }
            screen.brightness = dimmed
        } else if let previous = before {
            screen.brightness = previous
            before = nil
        }
    }
}

private struct NightButtonStyle: ButtonStyle {
    let on: Bool

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .type(.bodyStrong)
            .foregroundStyle(Palette.text)
            .padding(.horizontal, 24)
            .tall(52)
            .overlay {
                RoundedRectangle(cornerRadius: Corner.row, style: .continuous).strokeBorder(on ? Palette.text : Palette.line, lineWidth: on ? 2 : 1)
            }
            .contentShape(Rectangle())
            .opacity(configuration.isPressed ? 0.7 : 1)
    }
}

private struct NightValue: View {
    let reading: GlucoseReading

    private var measurable: Bool { (40...400).contains(reading.mgdl) }
    private var trend: GlucoseReading.Trend? { reading.trend }
    private var value: String { measurable ? "\(reading.mgdl)" : reading.mgdl < 40 ? tr("DÜŞÜK") : tr("YÜKSEK") }
    private var unit: String {
        [measurable ? "mg/dL" : reading.mgdl < 40 ? tr("40 mg/dL altı") : tr("400 mg/dL üstü"), trend?.spoken].compactMap { $0 }.joined(separator: ", ")
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 16) {
                Text(value)
                    // Rakam ekranı doldurur; sığmazsa küçülür.
                    .font(.number(200))
                    .lineLimit(1)
                    .minimumScaleFactor(0.2)
                if let trend {
                    HStack(spacing: 0) { ForEach(Array(trend.symbols.enumerated()), id: \.offset) { Image(systemName: $1) } }
                        .font(.system(size: trend.symbols.count > 1 ? 36 : 56, weight: .bold))
                        .fixedSize()
                }
            }
            Text(unit).type(.question).foregroundStyle(Palette.textMuted)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel([reading.valueText, trend?.spoken].compactMap { $0 }.joined(separator: ", "))
    }
}

private struct NightChart: View {
    private let points: [CurvePoint]
    private let pieces: [LevelPiece]
    private let limits = GlucoseLimits.current
    private let span: ClosedRange<Date>

    init(readings: [GlucoseReading], now: Date) {
        span = now.addingTimeInterval(-3 * 3600)...now
        let shown = readings.filter { [span] in span.contains($0.time) }
        points = zip(shown, chartSegments(shown.map(\.time))).map { CurvePoint(x: $0.time.timeIntervalSinceReferenceDate, value: Double($0.mgdl), segment: $1) }
        pieces = levelPieces(points, limits)
    }

    private func color(_ level: GlucoseLevel) -> Color {
        switch level {
        case .urgent: Palette.chartUrgent
        case .low: Palette.chartLow
        case .high: Palette.chartHigh
        case .inRange: Palette.glucose
        }
    }

    var body: some View {
        if let low = points.map(\.value).min(), let high = points.map(\.value).max() {
            Chart {
                RectangleMark(yStart: .value("mg/dL", Double(limits.low)), yEnd: .value("mg/dL", Double(limits.high)))
                    .foregroundStyle(Palette.glucoseBand)
                ForEach(Array(pieces.enumerated()), id: \.offset) { index, piece in
                    ForEach(Array(piece.points.enumerated()), id: \.offset) { _, point in
                        LineMark(x: .value(tr("Saat"), Date(timeIntervalSinceReferenceDate: point.x)), y: .value("mg/dL", min(point.value, heroScale.upperBound)), series: .value("", index))
                    }
                    .lineStyle(StrokeStyle(lineWidth: piece.level == .urgent ? 4 : 2))
                    .foregroundStyle(color(piece.level))
                }
                ForEach(Array(points.enumerated()), id: \.offset) { _, point in
                    let level = limits.level(point.value)
                    PointMark(x: .value(tr("Saat"), Date(timeIntervalSinceReferenceDate: point.x)), y: .value("mg/dL", min(point.value, heroScale.upperBound)))
                        .symbolSize(level == .urgent ? 60 : 28).foregroundStyle(color(level))
                }
            }
            .chartXScale(domain: span)
            .chartYScale(domain: heroScale)
            .chartXAxis {
                AxisMarks(values: .stride(by: .hour)) { mark in
                    AxisGridLine().foregroundStyle(Palette.line)
                    if let time = mark.as(Date.self) { AxisValueLabel { Text(formatClock(time)).type(.chartLabel).foregroundStyle(Palette.textMuted) } }
                }
            }
            .chartYAxis {
                AxisMarks(values: chartTicks.map(Double.init)) { mark in
                    AxisGridLine().foregroundStyle(Palette.line)
                    if let value = mark.as(Double.self) { AxisValueLabel { Text("\(Int(value))").type(.chartLabel).foregroundStyle(Palette.textMuted) } }
                }
            }
            .frame(height: 220)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(tr("Son 3 saat: en düşük {0}, en yüksek {1} mg/dL.", Int(low), Int(high)))
            Text(limits.note).type(.secondary).foregroundStyle(Palette.textMuted)
        }
    }
}
