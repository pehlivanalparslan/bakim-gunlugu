import BakimCore
import SwiftUI

/// Üst bölümlerdeki eğrinin altına yazılan saatler; kenarda kesilecek yazı konmaz.
struct HourLabels: View {
    let marks: [(x: Double, text: String)]
    static let day: [(x: Double, text: String)] = [(0.25, "06:00"), (0.5, "12:00"), (0.75, "18:00")]
    static func part(_ part: DayPart) -> [(x: Double, text: String)] {
        [1, 2].map { (Double($0) / 3, String(format: "%02d:00", part.rawValue * 6 + $0 * 2)) }
    }

    var body: some View {
        GeometryReader { space in
            ForEach(Array(marks.enumerated()), id: \.offset) { _, mark in
                Text(mark.text).position(x: CGFloat(mark.x) * space.size.width, y: 9)
            }
        }
        .type(TypeStyle(size: 13, weight: .semibold, maxScale: 1))
        .frame(height: 18)
        .accessibilityHidden(true)
    }
}

/// Günlüğün üst bölümü: gün, günün eğrisi ve sunucunun hesapladığı özet. Bilgi üç tasarımda aynıdır.
struct DiaryHero: View {
    let view: DayView
    let personal: Bool
    /// Geçmişi göremeyen kişide nil.
    let go: ((String) -> Void)?

    /// Üst bölümün ve durum çubuğunun rengi.
    static var top: Color { Design.current == .damla ? Palette.background : Palette.sky }

    private var front: Color { Design.current == .damla ? Palette.text : Palette.onSky }
    private var muted: Color { Design.current == .damla ? Palette.textMuted : Palette.onSkyMuted }
    private var curve: [CurvePoint] { dayCurve(view) }

    var body: some View {
        Group {
            switch Design.current {
            case .ufuk: ufuk
            case .kadran: kadran
            case .damla: damla
            }
        }
        .frame(maxWidth: .infinity)
        .background(Self.top)
    }

    private var header: some View {
        let title = dayTitle(view.day, today: view.today)
        return VStack(spacing: 8) {
            HStack(spacing: 8) {
                if let go { SquareButton(symbol: "chevron.left", label: tr("Önceki gün")) { go(addDays(view.day, -1)) } }
                VStack(spacing: 0) {
                    Text(title).type(.title)
                    Text(formatDay(view.day)).type(.secondary).foregroundStyle(muted)
                }
                .multilineTextAlignment(.center)
                .frame(maxWidth: .infinity)
                .accessibilityElement(children: .ignore)
                .accessibilityLabel("\(title), \(formatDay(view.day))")
                .accessibilityAddTraits(.isHeader)
                if let go {
                    SquareButton(symbol: "chevron.right", label: tr("Sonraki gün")) {
                        let next = addDays(view.day, 1)
                        go(next == view.today ? "today" : next)
                    }
                    .disabled(view.day == view.today)
                }
            }
            Text(personal ? tr("Kişisel günlük, saat {0} (Türkiye).", formatDateTime(view.now)) : tr("Örnek veri, örnek saat {0} (Türkiye).", formatDateTime(view.now)))
                .type(TypeStyle(size: 13)).foregroundStyle(muted)
                .multilineTextAlignment(.center)
        }
        .foregroundStyle(front)
        .frame(maxWidth: 600)
        .padding(.horizontal, 20)
        .padding(.top, 8)
    }

    @ViewBuilder
    private func facts(_ front: Color, _ muted: Color) -> some View {
        if let overview = view.overview, overview.readings != nil || overview.meals != nil {
            OverviewFacts(overview: overview, front: front, muted: muted).frame(maxWidth: 600).padding(.horizontal, 20)
        }
    }

    private var top: Double { max(230, (curve.map(\.value).max() ?? 0) + 15) }

    private var ufuk: some View {
        VStack(spacing: 0) {
            header
            if !curve.isEmpty {
                Terrain(points: curve, range: 30...top, lineWidth: 3, marksLatest: view.day == view.today).frame(height: 150).padding(.top, 8)
            }
            VStack(spacing: 14) {
                if !curve.isEmpty { HourLabels(marks: HourLabels.day).foregroundStyle(Palette.onGroundMuted) }
                facts(Palette.onGround, Palette.onGroundMuted)
            }
            .padding(.top, curve.isEmpty ? 16 : 6)
            .padding(.bottom, 20)
            .frame(maxWidth: .infinity)
            .background(Palette.ground)
            .padding(.top, curve.isEmpty ? 16 : 0)
        }
    }

    private var kadran: some View {
        VStack(spacing: 16) {
            header
            if !curve.isEmpty {
                Dial(points: curve, lineWidth: 4, marksLatest: view.day == view.today)
                    .frame(width: 208, height: 208)
                    .padding(22)
                    .overlay {
                        VStack { Text(verbatim: "12"); Spacer(); Text(verbatim: "00") }
                        HStack { Text(verbatim: "06"); Spacer(); Text(verbatim: "18") }
                    }
                    .overlay {
                        if let average = view.overview?.averageMgDl {
                            VStack(spacing: 0) {
                                Text(verbatim: "\(average)").type(TypeStyle(size: 44, maxScale: 1, number: true)).lineLimit(1)
                                Text(tr("ortalama")).lineLimit(1).minimumScaleFactor(0.7)
                            }
                            .foregroundStyle(Palette.onGround)
                            .frame(width: 84)
                        }
                    }
                    .type(TypeStyle(size: 14, weight: .semibold, maxScale: 1))
                    .foregroundStyle(front)
                    .accessibilityHidden(true)
            }
            facts(front, muted)
        }
        .padding(.bottom, 20)
    }

    private var damla: some View {
        VStack(spacing: 14) {
            header
            VStack(spacing: 12) {
                if !curve.isEmpty {
                    VStack(spacing: 4) {
                        DotCurve(points: curve, range: 40...top, dot: 1.4, marksLatest: view.day == view.today).frame(height: 96)
                        HourLabels(marks: HourLabels.day)
                    }
                    .frame(maxWidth: 600)
                    .padding(.horizontal, 20)
                }
                facts(Palette.onSky, Palette.onSkyMuted)
            }
            .foregroundStyle(Palette.onSky)
            .padding(.vertical, 18)
            .frame(maxWidth: .infinity)
            .background(Palette.sky, in: UnevenRoundedRectangle(topLeadingRadius: 30, topTrailingRadius: 30, style: .continuous))
        }
    }
}

/// Günün sensör ve öğün özeti. Sunucu hesaplar; burada yorum veya uyarı rengi yoktur.
private struct OverviewFacts: View {
    let overview: DayOverview
    let front: Color
    let muted: Color
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(tr("Günün özeti")).type(.section).accessibilityAddTraits(.isHeader)
            let column = GridItem(.flexible(), spacing: 16, alignment: .topLeading)
            LazyVGrid(columns: typeSize.isAccessibilitySize ? [column] : [column, column], alignment: .leading, spacing: 14) {
                if let readings = overview.readings {
                    tile(tr("Ortalama şeker"), overview.averageMgDl.map(String.init), "mg/dL", tr("Ölçüm yok"), readings > 0 ? tr("{0} sensör ölçümü", readings) : nil)
                    tile(tr("En düşük – en yüksek"), range, "mg/dL", tr("Ölçüm yok"))
                }
                if let meals = overview.meals {
                    tile(tr("Karbonhidrat"), overview.carbs, "g", meals > 0 ? tr("Bilinmiyor") : tr("Kayıt yok"), unknown)
                    tile(tr("Öğün"), meals > 0 ? String(meals) : nil, tr("kayıt"), tr("Kayıt yok"))
                }
            }
        }
        .foregroundStyle(front)
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private var range: String? {
        guard let low = overview.lowestMgDl, let high = overview.highestMgDl else { return nil }
        return "\(low)–\(high)"
    }

    private var unknown: String? {
        guard let count = overview.mealsWithoutCarbs, count > 0, overview.carbs != nil else { return nil }
        return tr("{0} öğünün miktarı yazılmadı", count)
    }

    private func tile(_ name: String, _ value: String?, _ unit: String, _ missing: String, _ about: String? = nil) -> some View {
        VStack(alignment: .leading, spacing: 1) {
            Text(name).type(.secondary).foregroundStyle(muted)
            if let value {
                HStack(alignment: .firstTextBaseline, spacing: 4) {
                    Text(value).type(TypeStyle(size: 28, number: true))
                    Text(unit).type(.secondary)
                }
            } else {
                Text(missing).type(.section)
            }
            if let about { Text(about).type(.secondary).foregroundStyle(muted) }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }
}

/// Kayıtların bir gün bölümü: Ufuk'ta saatin gökyüzü, Kadran'da saat çizgisi, Damla'da renkli kat.
struct DayPartSection<Row: View>: View {
    let part: DayPartItems
    /// Damla'da köşelerin arkasında görünen, önceki katın rengi.
    let over: Color
    @ViewBuilder let row: (Item) -> Row

    static func color(_ part: DayPart) -> Color {
        switch (Design.current, part) {
        case (.ufuk, .night): Palette.blockD
        case (.ufuk, .morning): Palette.blockB
        case (.ufuk, .afternoon): Palette.blockA
        case (.ufuk, .evening): Palette.blockC
        case (.kadran, _): Palette.background
        case (.damla, .night): Palette.blockB
        case (.damla, .morning): Palette.blockC
        case (.damla, .afternoon): Palette.blockA
        case (.damla, .evening): Palette.blockD
        }
    }

    private var back: Color { Self.color(part.part) }
    private var front: Color {
        switch (Design.current, part.part) {
        case (.ufuk, .night), (.damla, .evening): Palette.onBlockD
        default: Palette.text
        }
    }
    private var top: Double { max(230, (part.curve.map(\.value).max() ?? 0) + 15) }

    var body: some View {
        switch Design.current {
        case .ufuk: ufuk
        case .kadran: kadran
        case .damla: damla
        }
    }

    private var heading: some View {
        VStack(alignment: .leading, spacing: 0) {
            ViewThatFits(in: .horizontal) {
                HStack(alignment: .firstTextBaseline, spacing: 10) { title; Spacer(minLength: 0); hours }
                VStack(alignment: .leading, spacing: 0) { title; hours }
            }
            if let range = part.range { Text(tr("Sensör {0}", range)).type(.secondary) }
        }
        .foregroundStyle(front)
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isHeader)
    }

    private var title: some View { Text(part.part.name).type(.question) }
    private var hours: some View { Text(part.part.hours).type(.secondary) }

    @ViewBuilder
    private var rows: some View {
        if !part.items.isEmpty { VStack(spacing: 0) { ForEach(part.items) { row($0) } }.rowCard() }
    }

    private var ufuk: some View {
        VStack(spacing: 0) {
            heading.padding(.horizontal, 20).padding(.top, 16).padding(.bottom, part.curve.isEmpty ? 10 : 0)
            if !part.curve.isEmpty {
                Terrain(points: part.curve, range: 20...top, lineWidth: 3, marksLatest: false, limit: front).frame(height: 88)
            }
            VStack(spacing: 10) {
                if !part.curve.isEmpty { HourLabels(marks: HourLabels.part(part.part)).foregroundStyle(Palette.onGroundMuted) }
                rows.padding(.horizontal, 12)
            }
            .padding(.top, part.curve.isEmpty ? 0 : 4)
            .padding(.bottom, part.items.isEmpty ? 8 : 16)
            .background(part.curve.isEmpty ? back : Palette.ground)
        }
        .background(back)
    }

    private var kadran: some View {
        HStack(alignment: .top, spacing: 12) {
            VStack(spacing: 0) {
                Circle().strokeBorder(Palette.accent, lineWidth: 4).frame(width: 18, height: 18)
                Rectangle().fill(Palette.accent).frame(width: 3)
            }
            .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 12) {
                HStack(spacing: 12) {
                    heading
                    if !part.curve.isEmpty {
                        Dial(points: part.curve.map { CurvePoint(x: (Double(part.part.rawValue) + $0.x) / 4, value: $0.value, segment: $0.segment) },
                             lineWidth: 2.6, ticks: false, marksLatest: false)
                            .frame(width: 68, height: 68)
                    }
                }
                rows
            }
            .padding(.bottom, 18)
        }
        .padding(.horizontal, 12)
    }

    private var damla: some View {
        VStack(spacing: 10) {
            heading.padding(.horizontal, 8)
            if !part.curve.isEmpty {
                VStack(spacing: 2) {
                    DotCurve(points: part.curve, range: 40...top, dot: 1.8, marksLatest: false, band: Palette.surface.opacity(0.45), line: front).frame(height: 72)
                    HourLabels(marks: HourLabels.part(part.part)).foregroundStyle(front)
                }
                .padding(.horizontal, 8)
            }
            rows
        }
        .padding(.horizontal, 12)
        .padding(.top, 16)
        .padding(.bottom, 20)
        .background(back, in: UnevenRoundedRectangle(topLeadingRadius: 30, topTrailingRadius: 30, style: .continuous))
        .background(over)
    }
}
