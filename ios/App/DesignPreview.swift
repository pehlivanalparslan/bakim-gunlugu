import BakimCore
import SwiftUI

/// Tasarımın canlı ekranının küçük çizimi.
struct DesignPreview: View {
    let design: Design

    /// Örnek gün: sabah yükselen, sonra inen eğri.
    private static let values: [Double] = [118, 104, 88, 64, 72, 96, 110, 118, 160, 204, 176, 150, 128, 112, 124, 142]
    private static let sample = values.enumerated().map { CurvePoint(x: Double($0.offset) / 15, value: $0.element) }

    var body: some View {
        ZStack(alignment: .top) {
            Palette.of(.sky, design)
            switch design {
            case .ufuk: ufuk
            case .kadran: kadran
            case .damla: damla
            }
        }
        .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
        .dynamicTypeSize(.large)
        .accessibilityHidden(true)
    }

    /// Dar kartta da yanındaki şekle değmez ve kesilmez.
    private var value: some View {
        Text(verbatim: "142").font(.number(24, design)).lineLimit(1).minimumScaleFactor(0.6).foregroundStyle(Palette.of(.onSky, design))
    }

    private var ufuk: some View {
        ZStack(alignment: .topLeading) {
            HStack(spacing: 4) {
                value
                Spacer(minLength: 0)
                Circle().fill(Palette.of(.sun, design)).frame(width: 18, height: 18)
            }
            .padding(.horizontal, 8).padding(.top, 14)
            Terrain(points: Self.sample.map { CurvePoint(x: $0.x * 0.88, value: $0.value) }, range: -40...230, lineWidth: 2, lines: false, design: design, limits: .general).padding(.top, 56)
        }
    }

    private var kadran: some View {
        VStack(spacing: 8) {
            ZStack {
                Dial(points: Self.sample.map { CurvePoint(x: $0.x * 0.57, value: $0.value) }, lineWidth: 2.4, ticks: false, design: design, limits: .general)
                Text(verbatim: "142").font(.number(18, design)).foregroundStyle(Palette.of(.onGround, design))
            }
            // Yükseklik verilmezse kadran kartın yarısına sıkışır ve halka sayıya değer.
            .frame(height: 78)
            .padding(.horizontal, 6).padding(.top, 8)
            HStack(spacing: 4) {
                ForEach(0..<4, id: \.self) { _ in RoundedRectangle(cornerRadius: 4).fill(Palette.of(.accentSoft, design)).frame(height: 18) }
            }
            .padding(8)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            .background(Palette.of(.surface, design))
        }
    }

    private var damla: some View {
        VStack(spacing: 0) {
            HStack(alignment: .top, spacing: 0) {
                value
                Spacer(minLength: 0)
                DropCharacter(fill: Palette.of(.accent, design), face: Palette.of(.onAccent, design), pupil: Palette.of(.accent, design))
                    .frame(width: 22, height: 27)
            }
            .padding(.horizontal, 8).padding(.top, 12)
            DotCurve(points: Self.sample, range: 40...240, dot: 1.4, marksLatest: false, design: design, limits: .general).frame(height: 32).padding(.horizontal, 8)
            Spacer(minLength: 0)
            ZStack(alignment: .top) {
                ForEach(Array([ColorName.blockB, .blockC, .blockD].enumerated()), id: \.offset) { index, name in
                    UnevenRoundedRectangle(topLeadingRadius: 12, topTrailingRadius: 12).fill(Palette.of(name, design)).padding(.top, CGFloat(index) * 16)
                }
            }
            .frame(height: 56)
        }
    }
}
