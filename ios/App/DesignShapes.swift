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

/// Ufuk: eğrinin altı zemin, 180 üstü tepe örtüsü, 70 altı pembe dolgu.
struct Terrain: View {
    let points: [CurvePoint]
    /// Dünün eğrisi; yoksa boş.
    var back: [CurvePoint] = []
    var range: ClosedRange<Double> = 40...240
    var lineWidth: CGFloat = 4
    var limits = true
    /// Son nokta yalnız güncel ölçümde işaretlenir.
    var marksLatest = true
    var design = Design.current
    var ground: Color?
    var limit: Color?
    /// Çizgilerin yeri; raporda kişinin hedefidir.
    var bounds = 70.0...180.0

    var body: some View {
        Canvas { context, size in
            func place(_ point: CurvePoint) -> CGPoint { CGPoint(x: point.x * size.width, y: level(point.value, size.height)) }
            func area(_ run: [CGPoint], to edge: CGFloat) -> Path {
                guard let first = run.first, let last = run.last else { return Path() }
                return path(run + [CGPoint(x: last.x, y: edge), CGPoint(x: first.x, y: edge)])
            }
            let high = level(bounds.upperBound, size.height), low = level(bounds.lowerBound, size.height)
            for run in back.runs { context.fill(area(run.map(place), to: size.height), with: .color(Palette.of(.ridge, design))) }
            for run in points.runs {
                let line = run.map(place)
                context.fill(area(line, to: size.height), with: .color(ground ?? Palette.of(.ground, design)))
                context.drawLayer { layer in
                    layer.clip(to: Path(CGRect(x: 0, y: 0, width: size.width, height: high)))
                    layer.fill(area(line, to: size.height), with: .color(Palette.of(.curveHigh, design)))
                }
                context.drawLayer { layer in
                    layer.clip(to: Path(CGRect(x: 0, y: low, width: size.width, height: max(0, size.height - low))))
                    layer.fill(area(line, to: 0), with: .color(Palette.of(.curveLow, design)))
                }
            }
            if limits {
                for y in [high, low] {
                    context.stroke(path([CGPoint(x: 0, y: y), CGPoint(x: size.width, y: y)]), with: .color((limit ?? Palette.of(.onSky, design)).opacity(0.5)),
                                   style: StrokeStyle(lineWidth: 1.5, dash: [2, 5]))
                }
            }
            for run in points.runs {
                context.stroke(path(run.map(place)), with: .color(Palette.of(.curve, design)), style: StrokeStyle(lineWidth: lineWidth, lineCap: .round, lineJoin: .round))
            }
            if marksLatest, let last = points.last.map(place) {
                context.fill(Path(ellipseIn: around(last, lineWidth * 2.6)), with: .color(Palette.of(.curve, design)))
                context.fill(Path(ellipseIn: around(last, lineWidth * 1.4)), with: .color(ground ?? Palette.of(.ground, design)))
            }
        }
        .accessibilityHidden(true)
    }

    /// Aralık dışındaki değer kenarda kalır; sayısı her zaman yanında yazar.
    nonisolated private func level(_ value: Double, _ height: CGFloat) -> CGFloat { CGFloat(Self.level(value, range)) * height }

    /// Değerin yükseklikteki payı, 0 üst kenar.
    nonisolated static func level(_ value: Double, _ range: ClosedRange<Double>) -> Double {
        (range.upperBound - min(max(value, range.lowerBound), range.upperBound)) / (range.upperBound - range.lowerBound)
    }
}

/// Kadran: 24 saat, 12:00 üstte. Açık halka 70–180 genel aralığıdır.
struct Dial: View {
    /// `x` günün saatidir, 0...1.
    let points: [CurvePoint]
    var lineWidth: CGFloat = 5
    var ticks = true
    var marksLatest = true
    var design = Design.current
    var face: Color?
    var ring: Color?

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
            context.stroke(Path(ellipseIn: around(center, (distance(70) + distance(180)) / 2 * radius)), with: .color(ring ?? Palette.of(.ridge, design)),
                           lineWidth: (distance(180) - distance(70)) * radius)
            if ticks {
                for hour in 0..<24 {
                    let main = hour % 6 == 0, day = Double(hour) / 24
                    context.stroke(path([spot(day, radius * (main ? 0.93 : 0.955)), spot(day, radius * 0.99)]),
                                   with: .color(Palette.of(.curve, design).opacity(main ? 1 : 0.55)), lineWidth: main ? 3 : 1.5)
                }
            }
            for run in points.runs {
                context.stroke(path(run.map(place)), with: .color(Palette.of(.curve, design)), style: StrokeStyle(lineWidth: lineWidth, lineCap: .round, lineJoin: .round))
                let wide = StrokeStyle(lineWidth: lineWidth * 2, lineCap: .round, lineJoin: .round)
                for part in run.split(whereSeparator: { $0.value <= 180 }) { context.stroke(path(part.map(place)), with: .color(Palette.of(.curveHigh, design)), style: wide) }
                for part in run.split(whereSeparator: { $0.value >= 70 }) { context.stroke(path(part.map(place)), with: .color(Palette.of(.curveLow, design)), style: wide) }
            }
            if marksLatest, let last = points.last {
                context.stroke(path([spot(last.x, radius * 0.46), spot(last.x, radius * 0.99)]), with: .color(Palette.of(.curve, design)), lineWidth: 2)
                context.fill(Path(ellipseIn: around(place(last), lineWidth * 2)), with: .color(face))
                context.fill(Path(ellipseIn: around(place(last), lineWidth * 1.6)), with: .color(Palette.of(.curve, design)))
            }
        }
        .aspectRatio(1, contentMode: .fit)
        .accessibilityHidden(true)
    }

    /// Merkezden uzaklık, yarıçapın payı olarak.
    nonisolated private func distance(_ value: Double) -> CGFloat { CGFloat(0.5 + (min(max(value, 40), 240) - 40) / 200 * 0.42) }
}

nonisolated private func around(_ center: CGPoint, _ radius: CGFloat) -> CGRect {
    CGRect(x: center.x - radius, y: center.y - radius, width: radius * 2, height: radius * 2)
}

/// Damla: her ölçüm bir nokta; 180 üstü yukarı, 70 altı aşağı bakan üçgendir.
struct DotCurve: View {
    let points: [CurvePoint]
    var range: ClosedRange<Double> = 50...220
    var dot: CGFloat = 2.6
    var marksLatest = true
    var design = Design.current
    var band: Color?
    var line: Color?

    var body: some View {
        Canvas { context, size in
            let line = line ?? Palette.of(.curve, design)
            func level(_ value: Double) -> CGFloat {
                CGFloat((range.upperBound - min(max(value, range.lowerBound), range.upperBound)) / (range.upperBound - range.lowerBound)) * size.height
            }
            func place(_ point: CurvePoint) -> CGPoint { CGPoint(x: 9 + point.x * (size.width - 18), y: level(point.value)) }
            context.fill(Path(roundedRect: CGRect(x: 0, y: level(180), width: size.width, height: level(70) - level(180)), cornerRadius: 10),
                         with: .color(band ?? Palette.of(.ridge, design)))
            for run in points.runs {
                context.stroke(path(run.map(place)), with: .color(line), lineWidth: 1.5)
                for point in run {
                    let at = place(point)
                    if point.value > 180 || point.value < 70 {
                        let up: CGFloat = point.value > 180 ? -1 : 1
                        let mark = path([CGPoint(x: at.x, y: at.y + up * dot * 2), CGPoint(x: at.x + dot * 1.8, y: at.y - up * dot * 1.2), CGPoint(x: at.x - dot * 1.8, y: at.y - up * dot * 1.2)])
                        context.fill(mark, with: .color(Palette.of(point.value > 180 ? .curveHigh : .curveLow, design)))
                    } else {
                        context.fill(Path(ellipseIn: around(at, dot)), with: .color(line))
                    }
                }
            }
            if marksLatest, let last = points.last { context.fill(Path(ellipseIn: around(place(last), 8)), with: .color(line)) }
        }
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
