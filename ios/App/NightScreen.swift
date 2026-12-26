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
                NightValue(reading: last, stale: stale)
                let passed = formatAge(last.ageMinutes(now: now)), clock = formatClock(last.time)
                Text(stale ? "\(tr("Güncel değil")) · \(clock) · \(passed)" : "\(passed) · \(tr("Ölçüm {0}", clock))").type(.title)
                if stale { Text(staleText(last, now: now)).type(.section).foregroundStyle(Palette.noticeText) }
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
                RoundedRectangle(cornerRadius: 18, style: .continuous).strokeBorder(on ? Palette.text : Palette.line, lineWidth: on ? 2 : 1)
            }
            .contentShape(Rectangle())
            .opacity(configuration.isPressed ? 0.7 : 1)
    }
}

private struct NightValue: View {
    let reading: GlucoseReading
    let stale: Bool

    private var measurable: Bool { (40...400).contains(reading.mgdl) }
    private var trend: GlucoseReading.Trend? { stale ? nil : reading.trend }
    private var value: String { measurable ? "\(reading.mgdl)" : reading.mgdl < 40 ? tr("DÜŞÜK") : tr("YÜKSEK") }
    private var unit: String {
        [measurable ? "mg/dL" : reading.mgdl < 40 ? tr("40 mg/dL altı") : tr("400 mg/dL üstü"), trend?.spoken].compactMap { $0 }.joined(separator: ", ")
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 16) {
                Text(value)
                    // Rakam ekranı doldurur; sığmazsa küçülür.
                    .font(.system(size: stale ? 100 : 200, weight: .semibold).monospacedDigit())
                    .lineLimit(1)
                    .minimumScaleFactor(0.2)
                    .foregroundStyle(stale ? Palette.textMuted : Palette.text)
                if let trend {
                    HStack(spacing: 0) { ForEach(Array(trend.symbols.enumerated()), id: \.offset) { Image(systemName: $1) } }
                        .font(.system(size: trend.symbols.count > 1 ? 36 : 56, weight: .bold))
                        .fixedSize()
                }
            }
            Text(unit).type(.question).foregroundStyle(Palette.textMuted)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel([stale ? tr("Güncel değil") : nil, reading.valueText, trend?.spoken].compactMap { $0 }.joined(separator: ", "))
    }
}

private struct NightChart: View {
    private struct Point: Identifiable {
        let id: Date
        let value: Int
        let segment: Int
    }

    private let points: [Point]
    private let span: ClosedRange<Date>

    init(readings: [GlucoseReading], now: Date) {
        span = now.addingTimeInterval(-3 * 3600)...now
        let shown = readings.filter { [span] in span.contains($0.time) }
        points = zip(shown, chartSegments(shown.map(\.time))).map { Point(id: $0.time, value: $0.mgdl, segment: $1) }
    }

    var body: some View {
        if let low = points.map(\.value).min(), let high = points.map(\.value).max() {
            let range = chartValueRange([low, high])
            Chart {
                RectangleMark(yStart: .value("mg/dL", generalRange.lowerBound), yEnd: .value("mg/dL", generalRange.upperBound))
                    .foregroundStyle(Palette.glucoseBand)
                ForEach(points) { point in
                    LineMark(x: .value(tr("Saat"), point.id), y: .value("mg/dL", point.value), series: .value("", point.segment))
                        .foregroundStyle(Palette.glucose)
                    PointMark(x: .value(tr("Saat"), point.id), y: .value("mg/dL", point.value))
                        .symbolSize(28).foregroundStyle(Palette.glucose)
                }
            }
            .chartXScale(domain: span)
            .chartYScale(domain: range.lowerBound...range.upperBound)
            .chartXAxis {
                AxisMarks(values: .stride(by: .hour)) { mark in
                    AxisGridLine().foregroundStyle(Palette.line)
                    if let time = mark.as(Date.self) { AxisValueLabel { Text(formatClock(time)).type(.chartLabel).foregroundStyle(Palette.textMuted) } }
                }
            }
            .chartYAxis {
                AxisMarks(values: [generalRange.lowerBound, generalRange.upperBound]) { mark in
                    if let value = mark.as(Int.self) { AxisValueLabel { Text("\(value)").type(.chartLabel).foregroundStyle(Palette.textMuted) } }
                }
            }
            .frame(height: 180)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(tr("Son 3 saat: en düşük {0}, en yüksek {1} mg/dL.", low, high))
            Text(tr("70–180 mg/dL genel aralıktır, kişisel hedef değildir.")).type(.secondary).foregroundStyle(Palette.textMuted)
        }
    }
}
