import BakimCore
import Charts
import SwiftUI

/// Her öğünden sonra şekerin gidişi ve bolusun zamanı.
struct MealsReport: View {
    let outcomes: MealOutcomes
    let personal: Bool
    @State private var highestFirst = false
    @State private var shown = page

    private static let page = 20

    var body: some View {
        muted("\(formatDayMonth(outcomes.from)) – \(formatDayMonth(outcomes.to)), \(outcomes.meals.count) öğün.\(personal ? "" : " Örnek veri.")")
            .padding(.horizontal, 8)
        timing.card()
        if let similar = outcomes.similar, !similar.isEmpty { same(similar).card() }
        if outcomes.meals.isEmpty {
            muted("Bu dönemde öğün kaydı yok. Öğünleri + düğmesiyle ekleyebilirsiniz.").padding(.horizontal, 8)
        } else {
            Segments(label: "Sıralama", options: [(false, "En yeni"), (true, "En çok yükselten")], selection: $highestFirst)
                .onChange(of: highestFirst) { shown = Self.page }
            let list = highestFirst ? outcomes.highestFirst : outcomes.meals
            if list.isEmpty { muted("Yükselişi hesaplanabilen öğün yok.").padding(.horizontal, 8) }
            LazyVStack(spacing: 12) {
                ForEach(list.prefix(shown)) { MealCard(meal: $0, target: outcomes.target).card() }
            }
            if list.count > shown {
                Button("Daha fazla göster (\(list.count - shown))") { shown += Self.page }.buttonStyle(SecondaryButtonStyle())
            }
        }
    }

    private var timing: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("Bolusu ne zaman yaptınız?").sectionTitle()
            if let early = outcomes.timing.early, let late = outcomes.timing.late {
                HStack(alignment: .top, spacing: 24) {
                    group("En az 10 dakika önce", early)
                    group("Daha geç", late)
                }
            }
            Text(outcomes.timing.text).type(.body)
            muted(outcomes.timing.note)
        }
    }

    private func same(_ similar: [SimilarMeals]) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("Benzer öğünler").sectionTitle()
            muted("Aynı adla kaydettiğiniz öğünler. Karşılaştırmak istediklerinize aynı adı verin.")
            ForEach(similar, id: \.name) { CareRow(title: $0.name, about: $0.text, value: $0.rise, status: $0.range) }
            muted("Fark tek başına öğünden kaynaklanmayabilir; porsiyon, bolus zamanı, egzersiz ve hastalık da değiştirir.")
        }
    }

    private func group(_ label: String, _ group: MealOutcomes.Group) -> some View {
        VStack(alignment: .leading, spacing: 1) {
            muted(label)
            Text("+\(group.medianRiseMgDl) mg/dL").type(.section)
            muted("\(group.meals) öğün")
        }
        .accessibilityElement(children: .combine)
    }
}

@MainActor private func muted(_ text: String) -> some View {
    Text(text).type(.secondary).foregroundStyle(Palette.textMuted)
}

private struct MealCard: View {
    let meal: MealOutcome
    let target: Target

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            muted(formatDateTime(meal.at) + (meal.carbsG.map { ", \(formatNumber($0)) g karbonhidrat" } ?? ""))
            Text(meal.name ?? "Öğün").type(.bodyStrong).accessibilityAddTraits(.isHeader)
            if let rise = meal.riseMgDl, let start = meal.startMgDl, let peak = meal.peakMgDl, let minute = meal.peakMinute {
                Text("+\(rise) mg/dL").type(.section)
                muted("\(start) → \(peak), tepe \(minute). dakikada")
            } else if let start = meal.startMgDl {
                Text("Başlangıç \(start) mg/dL").type(.body)
            }
            if let low = meal.lowestMgDl, let minute = meal.lowestMinute {
                Text("Düşük: \(minute). dakikada \(low) mg/dL").type(.bodyStrong).foregroundStyle(Palette.rangeLow)
            }
            if let bolus = meal.bolus {
                HStack(alignment: .firstTextBaseline, spacing: 6) {
                    if inPlot(bolus) { Image(systemName: "circle.fill").font(.system(size: 8)).accessibilityHidden(true) }
                    Text(bolus.text).type(.body)
                }
            }
            if meal.points.count > 1 { chart }
            ForEach(meal.notes, id: \.self) { muted($0) }
            if let same = meal.same { muted("Bu adla \(same.meals) öğün var; ortanca yükseliş \(same.medianRiseMgDl) mg/dL.") }
        }
    }

    /// Grafik öğünden yarım saat önce başlar.
    private func inPlot(_ bolus: MealOutcome.Bolus) -> Bool { bolus.minutesBefore <= 30 }

    private var chart: some View {
        let values = meal.points.map(\.mgDl)
        let low = values.min() ?? 0, high = values.max() ?? 0
        let bottom = Double(min(60, low)), top = Double(max(200, high))
        return Chart {
            RectangleMark(xStart: .value("Başlangıç", -30.0), xEnd: .value("Bitiş", 240.0),
                          yStart: .value("Alt", Double(target.lowMgDl)), yEnd: .value("Üst", Double(target.highMgDl)))
                .foregroundStyle(Palette.glucoseBand)
            RuleMark(x: .value("Öğün", 0.0))
                .lineStyle(StrokeStyle(lineWidth: 1.5, dash: [6, 4])).foregroundStyle(Palette.textMuted)
            ForEach(Array(meal.runs.enumerated()), id: \.offset) { index, run in
                ForEach(run, id: \.minute) { point in
                    LineMark(x: .value("Dakika", Double(point.minute)), y: .value("mg/dL", Double(point.mgDl)), series: .value("Çizgi", index))
                        .lineStyle(StrokeStyle(lineWidth: 2, lineCap: .round, lineJoin: .round))
                        .foregroundStyle(Palette.glucose)
                }
            }
            if let bolus = meal.bolus, inPlot(bolus) {
                PointMark(x: .value("Bolus", -Double(bolus.minutesBefore)), y: .value("Alt", bottom)).symbolSize(50).foregroundStyle(Palette.text)
            }
        }
        .chartXScale(domain: -30.0...240.0)
        .chartYScale(domain: bottom...top)
        .chartXAxis {
            AxisMarks(values: [0.0, 60.0, 120.0, 180.0, 240.0]) { mark in
                let minute = Int(mark.as(Double.self) ?? 0)
                AxisValueLabel(anchor: minute == 240 ? .topTrailing : .top) {
                    Text(minute == 0 ? "öğün" : "\(minute / 60) sa").type(.chartLabel).foregroundStyle(Palette.textMuted)
                }
            }
        }
        .chartYAxis {
            AxisMarks(position: .leading, values: [Double(target.lowMgDl), Double(target.highMgDl)]) { mark in
                AxisValueLabel {
                    Text("\(Int(mark.as(Double.self) ?? 0))").type(.chartLabel).foregroundStyle(Palette.textMuted)
                }
            }
        }
        .frame(height: 120)
        .padding(.top, 8)
        .dynamicTypeSize(...DynamicTypeSize.xLarge)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Öğün çevresinde şeker: en düşük \(low), en yüksek \(high) mg/dL.")
    }
}
