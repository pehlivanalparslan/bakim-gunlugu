import BakimCore
import SwiftUI

func bandColor(_ code: String) -> Color {
    switch code {
    case "VERY_LOW": Palette.rangeVeryLow
    case "LOW": Palette.rangeLow
    case "IN_RANGE": Palette.glucose
    case "HIGH": Palette.rangeHigh
    default: Palette.rangeVeryHigh
    }
}

/// Raporun üst bölümü: başlık, seçimler ve hedef aralıkta geçen süre. Resim üç tasarımda farklıdır; sayılar ve yazılar aynıdır.
struct ReportHero<Pickers: View>: View {
    /// Şeker raporu yüklenmediyse nil.
    let report: Report?
    @ViewBuilder let pickers: Pickers

    static var top: Color { Design.current == .damla ? Palette.blockB : Palette.sky }
    private var front: Color { Design.current == .damla ? Palette.text : Palette.onSky }
    private var muted: Color { Design.current == .damla ? Palette.text : Palette.onSkyMuted }

    var body: some View {
        VStack(spacing: 0) {
            VStack(alignment: .leading, spacing: 12) {
                Text(tr("Rapor")).type(.title).accessibilityAddTraits(.isHeader).frame(minHeight: 44).padding(.horizontal, 8).foregroundStyle(front)
                pickers
                if let report { share(report).padding(.horizontal, 8).padding(.top, 8) }
            }
            .frame(maxWidth: 616)
            .padding(.horizontal, 12)
            .padding(.top, 8)
            .padding(.bottom, 16)
            if let report, report.inRange != nil { picture(report) }
        }
        .frame(maxWidth: .infinity)
        .background(Self.top)
    }

    private func share(_ report: Report) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(tr("Hedef aralıkta geçen süre")).type(.section).accessibilityAddTraits(.isHeader)
            if let inRange = report.inRange {
                Text(formatPercent(inRange.percent)).type(TypeStyle(size: 72, number: true)).lineLimit(1).minimumScaleFactor(0.5)
                Text(tr("Günde ortalama {0}. {1}–{2} mg/dL, hedef en az %{3}.", perDay(inRange.percent), report.target.lowMgDl, report.target.highMgDl, report.target.goalPercent))
                    .type(.body).foregroundStyle(muted)
                if let change = report.changeText { Text("\(change).").type(.body).foregroundStyle(muted) }
            } else {
                Text(tr("Veri yok")).type(.question)
            }
        }
        .foregroundStyle(front)
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    @ViewBuilder
    private func picture(_ report: Report) -> some View {
        switch Design.current {
        case .ufuk: hours(report)
        case .kadran: days(report)
        case .damla: drops(report)
        }
    }

    /// Dönemin tipik günü.
    @ViewBuilder
    private func hours(_ report: Report) -> some View {
        let runs = hourRuns(report.hours)
        let points = runs.enumerated().flatMap { index, run in run.map { CurvePoint(x: (Double($0.hour) + 0.5) / 24, value: Double($0.median), segment: index) } }
        if !points.isEmpty {
            VStack(spacing: 0) {
                Terrain(points: points, range: 30...max(230, (points.map(\.value).max() ?? 0) + 15), marksLatest: false,
                        bounds: Double(report.target.lowMgDl)...Double(report.target.highMgDl))
                    .frame(height: 150)
                VStack(spacing: 6) {
                    HourLabels(marks: HourLabels.day)
                    note(tr("Tipik gün: her saatin ortanca değeri. Noktalı çizgiler hedefinizin sınırlarıdır."))
                }
                .foregroundStyle(Palette.onGroundMuted)
                .padding(.top, 6)
                .padding(.bottom, 18)
                .frame(maxWidth: .infinity)
                .background(Palette.ground)
            }
        }
    }

    /// Son günlerin halkaları.
    private func days(_ report: Report) -> some View {
        let shown = Array(report.daily.suffix(14))
        return VStack(spacing: 10) {
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 6), count: 7), spacing: 10) {
                ForEach(shown, id: \.day) { day in
                    let share = day.inRangePercent
                    ZStack {
                        Circle().stroke(Palette.ridge, lineWidth: 5)
                        if let share {
                            Circle().trim(from: 0, to: share / 100).stroke(Palette.onSky, style: StrokeStyle(lineWidth: 5)).rotationEffect(.degrees(-90))
                        }
                        Text(share.map { "\(Int($0.rounded()))" } ?? "–").type(TypeStyle(size: 16, weight: .bold, maxScale: 1)).lineLimit(1).minimumScaleFactor(0.6).padding(6)
                    }
                    .aspectRatio(1, contentMode: .fit)
                    .padding(3)
                }
            }
            .frame(maxWidth: 480)
            .accessibilityHidden(true)
            note(tr("Her halka bir gün: hedef aralıkta geçen süre, yüzde. Son {0} gün, soldan sağa eskiden yeniye.", shown.count))
        }
        .foregroundStyle(Palette.onSky)
        .padding(.horizontal, 20)
        .padding(.bottom, 20)
    }

    /// Dönemin 100 parçaya bölünmüş hali; renkler aşağıdaki listede adıyla yazar.
    private func drops(_ report: Report) -> some View {
        let shares = hundredShares(report.bands)
        return VStack(spacing: 10) {
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 3), count: 20), spacing: 5) {
                ForEach(Array(shares.enumerated()), id: \.offset) { _, code in
                    Image(systemName: "drop.fill").resizable().scaledToFit().foregroundStyle(bandColor(code)).frame(height: 18)
                }
            }
            .padding(12)
            .background(Palette.surface, in: RoundedRectangle(cornerRadius: Corner.card, style: .continuous))
            .frame(maxWidth: 480)
            .accessibilityHidden(true)
            note(tr("Her damla ölçülen sürenin yüzde biridir. Renklerin adı aşağıdaki listede yazar."))
        }
        .foregroundStyle(front)
        .padding(.horizontal, 12)
        .padding(.bottom, 20)
    }

    private func note(_ text: String) -> some View {
        Text(text).type(TypeStyle(size: 13)).frame(maxWidth: 600, alignment: .leading).padding(.horizontal, 20)
    }
}
