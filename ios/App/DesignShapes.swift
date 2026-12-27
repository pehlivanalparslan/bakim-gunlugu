import BakimCore
import SwiftUI

private extension Array where Element == CurvePoint {
    /// Birleşik parçalar; tek kalan ölçüm de bir parçadır.
    var runs: [[CurvePoint]] {
        reduce(into: []) { runs, point in
            if runs.last?.last?.segment == point.segment { runs[runs.count - 1].append(point) } else { runs.append([point]) }
        }
    }
}

nonisolated private func path(_ points: [CGPoint]) -> Path { Path { $0.addLines(points) } }

/// Eğrinin aralık dışındaki rengi.
private func curveColor(_ level: GlucoseLevel, _ design: Design) -> Color {
    switch level {
    case .urgent: Palette.of(.curveUrgent, design)
    case .low: Palette.of(.curveLow, design)
    case .high: Palette.of(.curveHigh, design)
    case .inRange: Palette.of(.curve, design)
    }
}

/// Üst bölümlerdeki değer ekseni; grafikle aynıdır.
let heroScale = Double(chartScale.lowerBound)...Double(chartScale.upperBound)

/// Ufuk: eğrinin altı zemin, aralığın üstü sarı tepe örtüsü, altı kırmızı dolgu.
struct Terrain: View {
    let points: [CurvePoint]
    var range = heroScale
    var lineWidth: CGFloat = 4
    /// Sınırların noktalı çizgileri ve 100, 200, 300 mg/dL çizgileri.
    var lines = true
    /// Çizgilerin sağında yazan değerler.
    var numbers = false
    /// Son nokta yalnız güncel ölçümde işaretlenir.
    var marksLatest = true
    var design = Design.current
    var ground: Color?
    var limit: Color?
    let limits: GlucoseLimits

    var body: some View {
        Canvas { context, size in
            func place(_ point: CurvePoint) -> CGPoint { CGPoint(x: point.x * size.width, y: level(point.value, size.height)) }
            func area(_ run: [CGPoint], to edge: CGFloat) -> Path {
                guard let first = run.first, let last = run.last else { return Path() }
                return path(run + [CGPoint(x: last.x, y: edge), CGPoint(x: first.x, y: edge)])
            }
            let high = level(Double(limits.high), size.height), low = level(Double(max(limits.low, GlucoseLimits.urgent)), size.height)
            let urgent = level(Double(GlucoseLimits.urgent), size.height)
            for run in points.runs {
                let line = run.map(place)
                context.fill(area(line, to: size.height), with: .color(ground ?? Palette.of(.ground, design)))
                context.drawLayer { layer in
                    layer.clip(to: Path(CGRect(x: 0, y: 0, width: size.width, height: high)))
                    layer.fill(area(line, to: size.height), with: .color(Palette.of(.curveHigh, design)))
                }
                for (top, bottom, level) in [(low, urgent, GlucoseLevel.low), (urgent, size.height, .urgent)] where bottom > top {
                    context.drawLayer { layer in
                        layer.clip(to: Path(CGRect(x: 0, y: top, width: size.width, height: bottom - top)))
                        layer.fill(area(line, to: 0), with: .color(curveColor(level, design)))
                    }
                }
            }
            let front = limit ?? Palette.of(.onSky, design)
            if lines {
                for value in chartTicks.dropFirst() {
                    let y = max(level(Double(value), size.height), 0.5)
                    context.stroke(path([CGPoint(x: 0, y: y), CGPoint(x: size.width, y: y)]), with: .color(front.opacity(0.18)), lineWidth: 1)
                }
                for y in [high, level(Double(limits.low), size.height)] {
                    context.stroke(path([CGPoint(x: 0, y: y), CGPoint(x: size.width, y: y)]), with: .color(front.opacity(0.6)),
                                   style: StrokeStyle(lineWidth: 1.5, dash: [2, 5]))
                }
            }
            for run in points.runs {
                context.stroke(path(run.map(place)), with: .color(Palette.of(.curve, design)), style: StrokeStyle(lineWidth: lineWidth, lineCap: .round, lineJoin: .round))
            }
            if marksLatest, let latest = points.last {
                let last = place(latest), kind = limits.level(latest.value)
                context.fill(Path(ellipseIn: around(last, lineWidth * 2.6)), with: .color(Palette.of(.curve, design)))
                context.fill(Path(ellipseIn: around(last, lineWidth * 1.4)), with: .color(kind == .inRange ? ground ?? Palette.of(.ground, design) : curveColor(kind, design)))
            }
        }
        .overlay { if numbers { ScaleNumbers(range: range).foregroundStyle(limit ?? Palette.of(.onSky, design)) } }
        .accessibilityHidden(true)
    }

    /// Aralık dışındaki değer kenarda kalır; sayısı her zaman yanında yazar.
    nonisolated private func level(_ value: Double, _ height: CGFloat) -> CGFloat { CGFloat(Self.level(value, range)) * height }

    /// Değerin yükseklikteki payı, 0 üst kenar.
    nonisolated static func level(_ value: Double, _ range: ClosedRange<Double>) -> Double {
        (range.upperBound - min(max(value, range.lowerBound), range.upperBound)) / (range.upperBound - range.lowerBound)
    }
}

/// Çizgilerin değerleri, sağ kenarda çizginin altında.
struct ScaleNumbers: View {
    var range = heroScale

    var body: some View {
        GeometryReader { space in
            ForEach(chartTicks.dropFirst(), id: \.self) { value in
                Text(verbatim: "\(value)").position(x: space.size.width - 18, y: CGFloat(Terrain.level(Double(value), range)) * space.size.height + 9)
            }
        }
        .type(TypeStyle(size: 12, weight: .semibold, maxScale: 1))
    }
}

/// Kadran: 24 saat, 12:00 üstte. Açık halka kişinin aralığı, ince halkalar 100, 200, 300 ve 400 mg/dL'dir.
struct Dial: View {
    /// `x` günün saatidir, 0...1.
    let points: [CurvePoint]
    var lineWidth: CGFloat = 5
    var ticks = true
    var marksLatest = true
    var design = Design.current
    var face: Color?
    var ring: Color?
    let limits: GlucoseLimits

    var body: some View {
        Canvas { context, size in
            let radius = min(size.width, size.height) / 2, center = CGPoint(x: size.width / 2, y: size.height / 2)
            func spot(_ day: Double, _ distance: CGFloat) -> CGPoint {
                let angle = (day - 0.5) * 2 * .pi
                return CGPoint(x: center.x + distance * CGFloat(sin(angle)), y: center.y - distance * CGFloat(cos(angle)))
            }
            func place(_ point: CurvePoint) -> CGPoint { spot(point.x, distance(point.value) * radius) }
            let face = face ?? Palette.of(.ground, design)
            context.fill(Path(ellipseIn: around(center, radius)), with: .color(face))
            context.stroke(Path(ellipseIn: around(center, (distance(Double(limits.low)) + distance(Double(limits.high))) / 2 * radius)), with: .color(ring ?? Palette.of(.ridge, design)),
                           lineWidth: (distance(Double(limits.high)) - distance(Double(limits.low))) * radius)
            for value in chartTicks.dropFirst() {
                context.stroke(Path(ellipseIn: around(center, distance(Double(value)) * radius)), with: .color(Palette.of(.curve, design).opacity(0.22)), lineWidth: 1)
            }
            if ticks {
                for hour in 0..<24 {
                    let main = hour % 6 == 0, day = Double(hour) / 24
                    context.stroke(path([spot(day, radius * (main ? 0.93 : 0.955)), spot(day, radius * 0.99)]),
                                   with: .color(Palette.of(.curve, design).opacity(main ? 1 : 0.55)), lineWidth: main ? 3 : 1.5)
                }
            }
            for run in points.runs {
                context.stroke(path(run.map(place)), with: .color(Palette.of(.curve, design)), style: StrokeStyle(lineWidth: lineWidth, lineCap: .round, lineJoin: .round))
            }
            // 70 altı daha kalındır ve açık kenarla ayrılır.
            for piece in levelPieces(points, limits) where piece.level != .inRange {
                func stroke(_ color: Color, _ width: CGFloat) {
                    context.stroke(path(piece.points.map(place)), with: .color(color), style: StrokeStyle(lineWidth: lineWidth * width, lineCap: .round, lineJoin: .round))
                }
                if piece.level == .urgent { stroke(Palette.of(.curve, design), 3.2) }
                stroke(curveColor(piece.level, design), piece.level == .urgent ? 2.4 : 1.8)
            }
            if marksLatest, let last = points.last {
                context.stroke(path([spot(last.x, radius * 0.46), spot(last.x, radius * 0.99)]), with: .color(Palette.of(.curve, design)), lineWidth: 2)
                context.fill(Path(ellipseIn: around(place(last), lineWidth * 2)), with: .color(face))
                context.fill(Path(ellipseIn: around(place(last), lineWidth * 1.6)), with: .color(Palette.of(.curve, design)))
                context.fill(Path(ellipseIn: around(place(last), lineWidth * 1.1)), with: .color(curveColor(limits.level(last.value), design)))
            }
        }
        .aspectRatio(1, contentMode: .fit)
        .accessibilityHidden(true)
    }

    /// Merkezden uzaklık, yarıçapın payı olarak.
    nonisolated private func distance(_ value: Double) -> CGFloat { CGFloat(0.44 + min(max(value, 0), 400) / 400 * 0.46) }
}

nonisolated private func around(_ center: CGPoint, _ radius: CGFloat) -> CGRect {
    CGRect(x: center.x - radius, y: center.y - radius, width: radius * 2, height: radius * 2)
}

/// Damla: her ölçüm bir nokta; aralığın üstü yukarı, altı aşağı bakan üçgendir.
struct DotCurve: View {
    let points: [CurvePoint]
    var range = heroScale
    var numbers = false
    var dot: CGFloat = 2.6
    var marksLatest = true
    var design = Design.current
    var band: Color?
    var line: Color?
    let limits: GlucoseLimits

    var body: some View {
        Canvas { context, size in
            let line = line ?? Palette.of(.curve, design)
            func level(_ value: Double) -> CGFloat {
                CGFloat((range.upperBound - min(max(value, range.lowerBound), range.upperBound)) / (range.upperBound - range.lowerBound)) * size.height
            }
            func place(_ point: CurvePoint) -> CGPoint { CGPoint(x: 9 + point.x * (size.width - 18), y: level(point.value)) }
            context.fill(Path(roundedRect: CGRect(x: 0, y: level(Double(limits.high)), width: size.width, height: level(Double(limits.low)) - level(Double(limits.high))), cornerRadius: 6),
                         with: .color(band ?? Palette.of(.ridge, design)))
            for value in chartTicks.dropFirst() {
                let y = max(level(Double(value)), 0.5)
                context.stroke(path([CGPoint(x: 0, y: y), CGPoint(x: size.width, y: y)]), with: .color(line.opacity(0.18)), lineWidth: 1)
            }
            for run in points.runs {
                context.stroke(path(run.map(place)), with: .color(line), lineWidth: 1.5)
                for point in run {
                    let at = place(point)
                    let kind = limits.level(point.value)
                    if kind != .inRange {
                        let up: CGFloat = kind == .high ? -1 : 1, dot = kind == .urgent ? dot * 1.5 : dot
                        let mark = path([CGPoint(x: at.x, y: at.y + up * dot * 2), CGPoint(x: at.x + dot * 1.8, y: at.y - up * dot * 1.2), CGPoint(x: at.x - dot * 1.8, y: at.y - up * dot * 1.2)])
                        // Kenar çizgisi, sarı ve kırmızıyı her renkli katta ayırır.
                        context.stroke(mark, with: .color(line), style: StrokeStyle(lineWidth: dot * 0.8, lineJoin: .round))
                        context.fill(mark, with: .color(curveColor(kind, design)))
                    } else {
                        context.fill(Path(ellipseIn: around(at, dot)), with: .color(line))
                    }
                }
            }
            if marksLatest, let last = points.last {
                let kind = limits.level(last.value)
                context.fill(Path(ellipseIn: around(place(last), dot * 3)), with: .color(line))
                if kind != .inRange { context.fill(Path(ellipseIn: around(place(last), dot * 2.1)), with: .color(curveColor(kind, design))) }
            }
        }
        .overlay { if numbers { ScaleNumbers(range: range).foregroundStyle(line ?? Palette.of(.curve, design)) } }
        .accessibilityHidden(true)
    }
}

/// Damla karakteri. Durum her zaman yanında yazar; yüz tek başına anlam taşımaz.
struct DropCharacter: View {
    enum Mood { case calm, alert, unknown }
    var mood = Mood.calm
    var fill: Color
    var face: Color
    var pupil: Color

    var body: some View {
        Canvas { context, size in
            let scale = min(size.width / 104, size.height / 125)
            context.scaleBy(x: scale, y: scale)
            let drop = Path { p in
                p.move(to: CGPoint(x: 52, y: 3))
                p.addCurve(to: CGPoint(x: 100, y: 78), control1: CGPoint(x: 60, y: 20), control2: CGPoint(x: 100, y: 48))
                p.addCurve(to: CGPoint(x: 52, y: 122), control1: CGPoint(x: 100, y: 104), control2: CGPoint(x: 78, y: 122))
                p.addCurve(to: CGPoint(x: 4, y: 78), control1: CGPoint(x: 26, y: 122), control2: CGPoint(x: 4, y: 104))
                p.addCurve(to: CGPoint(x: 52, y: 3), control1: CGPoint(x: 4, y: 48), control2: CGPoint(x: 44, y: 20))
                p.closeSubpath()
            }
            context.fill(drop, with: .color(fill))
            func oval(_ x: CGFloat, _ y: CGFloat, _ width: CGFloat, _ height: CGFloat, _ color: Color) {
                context.fill(Path(ellipseIn: CGRect(x: x - width, y: y - height, width: width * 2, height: height * 2)), with: .color(color))
            }
            func stroke(_ line: Path) { context.stroke(line, with: .color(face), style: StrokeStyle(lineWidth: 3.6, lineCap: .round)) }
            func bar(_ x1: CGFloat, _ y1: CGFloat, _ x2: CGFloat, _ y2: CGFloat) { stroke(path([CGPoint(x: x1, y: y1), CGPoint(x: x2, y: y2)])) }
            switch mood {
            case .calm:
                for x in [CGFloat(38), 66] {
                    oval(x, 72, 8, 9.5, face)
                    oval(x + 2, 73, 4.2, 4.2, pupil)
                }
                stroke(Path { p in
                    p.move(to: CGPoint(x: 44, y: 91))
                    p.addQuadCurve(to: CGPoint(x: 61, y: 91), control: CGPoint(x: 52.5, y: 99))
                })
            case .alert:
                for x in [CGFloat(37), 67] {
                    oval(x, 70, 10, 12, face)
                    oval(x + 1, 71, 5, 5, pupil)
                }
                bar(27, 53, 42, 50)
                bar(77, 53, 62, 50)
                oval(52, 95, 6, 6.5, face)
            case .unknown:
                bar(29, 72, 46, 72)
                bar(58, 72, 75, 72)
                bar(44, 93, 60, 93)
            }
        }
        .aspectRatio(104 / 125, contentMode: .fit)
        .accessibilityHidden(true)
    }
}
