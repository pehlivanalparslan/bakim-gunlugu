import BakimCore
import SwiftUI

/// Canlı ekranın üst bölümü. Üç tasarım aynı bilgiyi gösterir: kaynak, değer, yön, yaş, saat, uyarı, son saatler ve günün toplamları.
struct LiveHero<Tools: View>: View {
    let source: String
    let readings: [GlucoseReading]
    let facts: [LiveFact]
    /// Ölçüm yokken değerin yerinde yazan metin; nil ise yükleniyordur.
    let missing: String?
    let now: Date
    /// Kayıt ekleyemeyen kişide nil. Seçim yapılmadıysa bütün türler açılır.
    let add: ((AddKind?) -> Void)?
    /// Doz bölümü kişiyle paylaşılmıyorsa veya günlük yoksa nil.
    let ask: (() -> Void)?
    @ViewBuilder let tools: Tools
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.colorScheme) private var scheme

    private var last: GlucoseReading? { readings.last }
    private var tone: LiveTone { LiveTone(last, now: now) }
    private var colors: LiveColors { LiveColors(tone) }
    private var limits: GlucoseLimits { .current }

    var body: some View {
        Group {
            switch Design.current {
            case .ufuk: ufuk
            case .kadran: kadran
            case .damla: damla
            }
        }
        .frame(maxWidth: .infinity)
        .background(colors.back)
    }

    // MARK: Ortak parçalar

    private var header: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 8) {
                Text(tr("Canlı şeker")).type(.title).accessibilityAddTraits(.isHeader)
                Spacer(minLength: 0)
                tools
            }
            Text(source).type(.bodyStrong)
        }
        .foregroundStyle(colors.front)
        .padding(.top, 8)
    }

    @ViewBuilder
    private func value(_ reading: GlucoseReading) -> some View { LatestValue(reading: reading, now: now, colors: colors) }

    @ViewBuilder
    private var absent: some View {
        if let missing { Text(missing).type(.question) } else { ProgressView(tr("Yükleniyor…")).tint(colors.front) }
    }

    /// Eski ölçümün nedeni, her tasarımda değerin hemen altında.
    @ViewBuilder
    private var warning: some View {
        if let last, tone == .stale {
            WarningText(staleText(last, now: now)).type(.body).foregroundStyle(colors.front).fixedSize(horizontal: false, vertical: true)
        }
    }

    @ViewBuilder
    private func askButton(_ back: Color, _ front: Color) -> some View {
        if let ask {
            Button(action: ask) {
                Label(tr("Şimdi ne yapmalı?"), systemImage: "safari")
                    .type(.section)
                    .foregroundStyle(front)
                    .frame(maxWidth: .infinity)
                    .tall(56)
                    .background(back, in: RoundedRectangle(cornerRadius: Corner.button, style: .continuous))
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
        }
    }

    private var noAlarm: String { tr("Alarm vermez; sensörün kendi uygulamasını açık tutun.") }

    private func hours(_ marks: [(x: Double, text: String)], scale: Double, inset: CGFloat = 0, last: Bool) -> some View {
        GeometryReader { space in
            ForEach(Array(marks.enumerated()), id: \.offset) { _, mark in
                // Kenarda kesilecek ve "Şimdi" ile çakışacak saat yazılmaz.
                let x = inset + CGFloat(mark.x * scale) * (space.size.width - 2 * inset)
                if x > 24, !last || mark.x < 0.86 { Text(mark.text).position(x: x, y: 9) }
            }
            if last { Text(tr("Şimdi")).fontWeight(.bold).position(x: min(inset + CGFloat(scale) * (space.size.width - 2 * inset), space.size.width - 26), y: 9) }
        }
        .type(TypeStyle(size: 13, weight: .semibold, maxScale: 1))
        .frame(height: 18)
        .accessibilityHidden(true)
    }

    private func factName(_ fact: LiveFact) -> String { fact.kind == .carbs ? tr("Bugün karbonhidrat") : tr("Bugün bolus") }

    // MARK: Ufuk

    private static var window: Double { 6 }
    /// Eğrinin sağında, eksenin sayıları için yer kalır.
    private static var room: Double { 0.9 }

    private var ufuk: some View {
        VStack(spacing: 0) {
            ZStack(alignment: .topTrailing) {
                if tone == .current, !typeSize.isAccessibilitySize {
                    Group {
                        if scheme == .dark { Image(systemName: "moon.fill").resizable().scaledToFit() } else { Circle() }
                    }
                    .foregroundStyle(Palette.sun)
                    .frame(width: 76, height: 76)
                    .padding(.top, 104)
                    .accessibilityHidden(true)
                }
                VStack(alignment: .leading, spacing: 10) {
                    header
                    if let last {
                        value(last)
                        warning
                    } else {
                        absent.padding(.vertical, 24)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .frame(maxWidth: 600)
            .padding(.horizontal, 20)
            let curve = liveCurve(readings, hours: Self.window, now: now)
            if !curve.isEmpty {
                Terrain(points: curve.map { CurvePoint(x: $0.x * Self.room, value: $0.value, segment: $0.segment) }, numbers: true,
                        marksLatest: tone != .stale, ground: colors.ground, limit: colors.front, limits: limits)
                    .frame(height: 220)
            }
            VStack(spacing: 16) {
                if !curve.isEmpty { hours(liveHours(Self.window, every: 2, now: now), scale: Self.room, last: true).foregroundStyle(colors.onGroundMuted) }
                VStack(spacing: 16) {
                    if !facts.isEmpty {
                        let layout = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 10)) : AnyLayout(HStackLayout(alignment: .top, spacing: 12))
                        layout {
                            ForEach(facts, id: \.name) { fact in
                                VStack(alignment: .leading, spacing: 0) {
                                    Text(fact.value).type(.question).foregroundStyle(colors.onGround)
                                    Text(factName(fact)).type(.secondary).foregroundStyle(colors.onGroundMuted)
                                }
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .accessibilityElement(children: .combine)
                            }
                        }
                    }
                    askButton(tone == .current ? Palette.groundButton : colors.onGround, tone == .current ? Palette.onGround : colors.ground)
                    Text("\(tr("Noktalı çizgiler aralığın sınırlarıdır.")) \(limits.note) \(noAlarm)")
                        .type(TypeStyle(size: 13)).foregroundStyle(colors.onGroundMuted).frame(maxWidth: .infinity, alignment: .leading)
                }
                .padding(.horizontal, 20)
            }
            .frame(maxWidth: 640)
            .padding(.top, 8)
            .padding(.bottom, 20)
            .frame(maxWidth: .infinity)
            .background(colors.ground)
        }
    }

    // MARK: Kadran

    private var kadran: some View {
        VStack(spacing: 0) {
            VStack(spacing: 14) {
                header.frame(maxWidth: .infinity, alignment: .leading)
                if let last {
                    dial(last)
                    VStack(spacing: 4) {
                        if tone != .stale { Text(liveTitle(last, now: now)).type(.question) }
                        AgeLine(reading: last, now: now, colors: colors)
                    }
                    .multilineTextAlignment(.center)
                    .accessibilityHidden(true)
                    warning
                } else {
                    absent.padding(.vertical, 40)
                }
                if !facts.isEmpty {
                    Text(facts.map { "\(factName($0)): \($0.value)" }.joined(separator: "\n")).type(.bodyStrong).foregroundStyle(colors.muted).multilineTextAlignment(.center)
                }
            }
            .foregroundStyle(colors.front)
            .frame(maxWidth: 600)
            .padding(.horizontal, 20)
            .padding(.bottom, 20)
            VStack(spacing: 14) {
                if let add { keys(add) }
                askButton(Palette.accent, Palette.onAccent)
                Text("\(tr("Kalın halka aralıktır, ince halkalar 100, 200, 300 ve 400 mg/dL'dir.")) \(limits.note) \(tr("Kadran son {0} saati çizer.", Int(dialHours))) \(noAlarm)")
                    .type(TypeStyle(size: 13)).foregroundStyle(Palette.textMuted).multilineTextAlignment(.center)
            }
            .frame(maxWidth: 608)
            .padding(16)
            .frame(maxWidth: .infinity)
            .background(Palette.surface, in: UnevenRoundedRectangle(topLeadingRadius: 22, topTrailingRadius: 22, style: .continuous))
        }
    }

    private func dial(_ reading: GlucoseReading) -> some View {
        Dial(points: dialCurve(readings, now: now), marksLatest: tone != .stale, face: colors.ground, ring: colors.ring, limits: limits)
            .overlay {
                VStack(spacing: 2) {
                    if tone == .stale {
                        Text(liveTitle(reading, now: now)).type(TypeStyle(size: 28, weight: .semibold, maxScale: 1)).lineLimit(2).minimumScaleFactor(0.6)
                        Text(lastReadingText(reading)).type(TypeStyle(size: 15, weight: .semibold, maxScale: 1.1)).lineLimit(3).minimumScaleFactor(0.7)
                    } else {
                        Text(reading.shortText).type(TypeStyle(size: 88, maxScale: 1, number: true)).lineLimit(1).minimumScaleFactor(0.4)
                        HStack(spacing: 6) {
                            if let trend = reading.trend { TrendSymbols(trend: trend).font(.system(size: 18, weight: .bold)) }
                            Text(reading.unitText).type(TypeStyle(size: 15, weight: .semibold, maxScale: 1.1)).lineLimit(2).minimumScaleFactor(0.7)
                        }
                    }
                }
                .foregroundStyle(colors.onGround)
                .multilineTextAlignment(.center)
                .frame(width: 136)
            }
            .padding(24)
            .overlay {
                VStack { Text(verbatim: "12"); Spacer(); Text(verbatim: "00") }.accessibilityHidden(true)
                HStack { Text(verbatim: "06"); Spacer(); Text(verbatim: "18") }.accessibilityHidden(true)
            }
            .type(TypeStyle(size: 15, weight: .semibold, maxScale: 1))
            .frame(maxWidth: 372)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(reading.spoken(now: now))
    }

    private func keys(_ add: @escaping (AddKind?) -> Void) -> some View {
        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 8), count: typeSize.isAccessibilitySize ? 2 : 4), spacing: 8) {
            key("fork.knife", AddKind.meal.title) { add(.meal) }
            key("syringe", AddKind.insulin.title) { add(.insulin) }
            key("drop", AddKind.fingerstick.title) { add(.fingerstick) }
            key("square.grid.2x2", tr("Diğer")) { add(nil) }
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel(tr("Kayıt ekle"))
    }

    private func key(_ symbol: String, _ title: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 8) {
                Image(systemName: symbol).font(.system(size: 24, weight: .medium)).foregroundStyle(Palette.accent).frame(height: 28)
                Text(title).type(TypeStyle(size: 15, weight: .bold)).lineLimit(1).minimumScaleFactor(0.7)
            }
            .foregroundStyle(Palette.text)
            .frame(maxWidth: .infinity)
            .tall(84)
            .background(Palette.accentSoft, in: RoundedRectangle(cornerRadius: Corner.row, style: .continuous))
            .outlined(Corner.row)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(title)
    }

    // MARK: Damla

    private var damla: some View {
        VStack(spacing: 0) {
            VStack(alignment: .leading, spacing: 12) {
                header
                if let last {
                    HStack(alignment: .bottom, spacing: 8) {
                        value(last).frame(maxWidth: .infinity, alignment: .leading)
                        if !typeSize.isAccessibilitySize { character.frame(width: 88, height: 106).padding(.bottom, 6) }
                    }
                    warning
                } else {
                    absent.padding(.vertical, 24)
                }
                let curve = liveCurve(readings, hours: 3, now: now)
                if !curve.isEmpty {
                    DotCurve(points: curve.map { CurvePoint(x: $0.x * Self.room, value: $0.value, segment: $0.segment) }, numbers: true, marksLatest: tone != .stale,
                             band: tone == .stale ? Color.white.opacity(0.35) : colors.ring, line: colors.front, limits: limits)
                        .frame(height: 170)
                    hours(liveHours(3, every: 1, now: now), scale: Self.room, inset: 9, last: true)
                }
                Text("\(tr("Açık renkli bant aralıktır.")) \(limits.note) \(noAlarm)").type(TypeStyle(size: 13))
            }
            .foregroundStyle(colors.front)
            .frame(maxWidth: 600)
            .padding(.horizontal, 20)
            .padding(.bottom, 18)
            ForEach(Array(facts.enumerated()), id: \.offset) { index, fact in
                block(index == 0 ? Palette.blockB : Palette.blockC, over: index == 0 ? colors.back : Palette.blockB, Palette.text) {
                    HStack(spacing: 14) {
                        RecordIcon(kind: fact.kind == .carbs ? .meal : .insulin)
                        VStack(alignment: .leading, spacing: 0) {
                            Text(fact.value).type(.title)
                            Text(factName(fact)).type(.body)
                        }
                        Spacer(minLength: 0)
                    }
                    .accessibilityElement(children: .combine)
                }
            }
            if ask != nil {
                block(Palette.blockD, over: facts.count > 1 ? Palette.blockC : facts.isEmpty ? colors.back : Palette.blockB, Palette.onBlockD) { askButton(Palette.accent, Palette.onAccent) }
            }
        }
    }

    private var character: some View {
        let mood: DropCharacter.Mood = switch tone {
        case .current: .calm
        case .low: .alert
        case .stale, .empty: .unknown
        }
        return DropCharacter(mood: mood, fill: tone == .current ? Palette.accent : colors.front, face: tone == .current ? Palette.onAccent : colors.back,
                             pupil: tone == .current ? Palette.accent : colors.front)
    }

    /// Üst üste duran renkli kat; köşelerin arkasında önceki katın rengi görünür.
    private func block(_ color: Color, over: Color, _ front: Color, @ViewBuilder content: () -> some View) -> some View {
        content()
            .foregroundStyle(front)
            .frame(maxWidth: 600)
            .padding(.horizontal, 20)
            .padding(.vertical, 16)
            .frame(maxWidth: .infinity)
            .background(color, in: UnevenRoundedRectangle(topLeadingRadius: 30, topTrailingRadius: 30, style: .continuous))
            .background(over)
    }
}

/// Üst bölümün duruma göre renkleri. Durum her zaman metinle de yazılır.
struct LiveColors {
    let back, front, muted, ground, onGround, onGroundMuted, ring: Color

    init(_ tone: LiveTone) {
        switch tone {
        case .current, .empty:
            (back, front, muted) = (Palette.sky, Palette.onSky, Palette.onSkyMuted)
            (ground, onGround, onGroundMuted, ring) = (Palette.ground, Palette.onGround, Palette.onGroundMuted, Palette.ridge)
        case .low:
            (back, front, muted) = (Palette.lowCard, Palette.onLow, Palette.onLow)
            (ground, onGround, onGroundMuted, ring) = (Palette.lowDeep, Palette.onLow, Palette.onLow, Palette.onLow.opacity(0.22))
        case .stale:
            (back, front, muted) = (Palette.staleCard, Palette.onStale, Palette.onStale)
            (ground, onGround, onGroundMuted, ring) = (Palette.onStale, Palette.staleCard, Palette.staleCard, Palette.staleCard.opacity(0.3))
        }
    }
}

struct TrendSymbols: View {
    let trend: GlucoseReading.Trend

    var body: some View {
        HStack(spacing: 0) { ForEach(Array(trend.symbols.enumerated()), id: \.offset) { Image(systemName: $1) } }
    }
}

extension GlucoseReading {
    fileprivate var measurable: Bool { (40...400).contains(mgdl) }
    fileprivate var shortText: String { measurable ? "\(mgdl)" : mgdl < 40 ? tr("DÜŞÜK") : tr("YÜKSEK") }
    fileprivate var unitText: String { measurable ? "mg/dL" : mgdl < 40 ? tr("40 mg/dL altı") : tr("400 mg/dL üstü") }

    /// Ekran okuyucunun söylediği; üç tasarımda aynıdır.
    fileprivate func spoken(now: Date) -> String {
        let stale = isStale(now: now)
        return [stale ? tr("Güncel değil") : nil, valueText, stale ? nil : trend?.spoken, formatAge(ageMinutes(now: now)),
                tr("ölçüm saati {0}", formatClock(time))].compactMap { $0 }.joined(separator: ", ")
    }
}

/// Üç nokta 5'er dakikadır ve süre geçtikçe boşalır; yaş ve saat yanında yazar.
private struct AgeLine: View {
    let reading: GlucoseReading
    let now: Date
    let colors: LiveColors

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 10) { parts }
            VStack(alignment: .leading, spacing: 6) { parts }
        }
    }

    @ViewBuilder
    private var parts: some View {
        HStack(spacing: 4) {
            ForEach(0..<3, id: \.self) { index in
                Circle().fill(index < reading.freshDots(now: now) ? colors.front : .clear)
                    .strokeBorder(colors.front, lineWidth: 2)
                    .frame(width: 9, height: 9)
            }
        }
        Text(formatAge(reading.ageMinutes(now: now))).type(.bodyStrong)
        // Eski ölçümün saati değeriyle birlikte yazar.
        if !reading.isStale(now: now) { Text(tr("Ölçüm {0}", formatClock(reading.time))).type(.body).foregroundStyle(colors.muted) }
    }
}

/// Büyük değer, yönü ve yaşı. Eski ölçüm büyük yazılmaz ve yönü gösterilmez; bakan kişi onu şimdiki değer sanmasın.
private struct LatestValue: View {
    let reading: GlucoseReading
    let now: Date
    let colors: LiveColors

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            if reading.isStale(now: now) {
                Text(liveTitle(reading, now: now)).type(.liveStale).fixedSize(horizontal: false, vertical: true)
                Text(lastReadingText(reading)).type(.section).fixedSize(horizontal: false, vertical: true)
            } else {
                current
                Text(liveTitle(reading, now: now)).type(.question).fixedSize(horizontal: false, vertical: true)
            }
            AgeLine(reading: reading, now: now, colors: colors)
        }
        .foregroundStyle(colors.front)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(reading.spoken(now: now))
    }

    private var current: some View {
        HStack(alignment: .bottom, spacing: 12) {
            Text(reading.shortText)
                .type(reading.measurable ? .liveValue : .liveWord)
                .tracking(reading.measurable ? -3 : -1)
                .lineLimit(1)
                .minimumScaleFactor(0.5)
            VStack(alignment: .leading, spacing: 6) {
                if let trend = reading.trend { TrendSymbols(trend: trend).font(.system(size: trend.symbols.count > 1 ? 24 : 34, weight: .bold)) }
                Text(reading.unitText).type(TypeStyle(size: 16, weight: .semibold)).fixedSize(horizontal: false, vertical: true)
            }
            .padding(.bottom, reading.measurable ? 20 : 12)
            .layoutPriority(1)
        }
    }
}

func staleText(_ reading: GlucoseReading, now: Date) -> String {
    let age = reading.ageMinutes(now: now)
    return age > 0
        ? tr("{0} yeni ölçüm gelmedi. Şu anki değer için sensörün kendi uygulamasına bakın.", formatDuration(age))
        : tr("Ölçümün saati telefonun saatinden ileride. Telefonun saatini kontrol edin; şu anki değer için sensörün kendi uygulamasına bakın.")
}
