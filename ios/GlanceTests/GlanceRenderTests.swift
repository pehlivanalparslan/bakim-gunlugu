import BakimCore
import SwiftUI
import XCTest

/// Kilit ekranı görünümlerini gerçek bileşen boyutlarında çizer; görüntü CI çıktısına eklenir.
@MainActor
final class GlanceRenderTests: XCTestCase {
    func testKilitEkraniGorunumleri() throws {
        // 23 Aralık 2026 13:05 (Türkiye)
        let time = Date(timeIntervalSince1970: 1_798_020_300)
        let glances: [Glance] = [
            .current(GlucoseReading(time: time, mgdl: 123, trend: .slightUp)),
            .current(GlucoseReading(time: time, mgdl: 401, trend: .doubleUp)),
            .current(GlucoseReading(time: time, mgdl: 39, trend: nil)),
            .stale(GlucoseReading(time: time, mgdl: 123, trend: .slightUp)),
            .noData, .needsApp,
        ]
        let sheet = VStack(alignment: .leading, spacing: 12) {
            ForEach(Array(glances.enumerated()), id: \.offset) { _, glance in
                HStack(spacing: 16) {
                    CircularGlance(glance: glance).frame(width: 58, height: 58).background(.white.opacity(0.2), in: Circle())
                    RectangularGlance(glance: glance).padding(.horizontal, 10).frame(width: 157, height: 62)
                        .background(.white.opacity(0.2), in: RoundedRectangle(cornerRadius: 14))
                }
                InlineGlance(glance: glance).font(.footnote)
            }
        }
        .padding().background(.black).foregroundStyle(.white).environment(\.colorScheme, .dark)
        try attach(sheet, "kilit")
    }

    /// Ana ekran, StandBy, canlı etkinlik ve Dynamic Island parçaları.
    func testAnaEkranVeCanliEtkinlikGorunumleri() throws {
        let readings = (0...36).reversed().map { step in
            GlucoseReading(time: Date.now.addingTimeInterval(Double(-step) * 300 - 60), mgdl: 128 + Int(62 * sin(Double(step) / 7)), trend: .slightUp)
        }
        var state = try XCTUnwrap(LiveState(readings))
        state.show(insulin: 1.5, carbs: 20)
        let glances: [Glance] = [state.glance(stale: false), state.glance(stale: true), .noData]
        func sheet(_ scheme: ColorScheme) -> some View {
            VStack(alignment: .leading, spacing: 14) {
                ForEach(Array(glances.enumerated()), id: \.offset) { _, glance in
                    HStack(alignment: .top, spacing: 14) {
                        SmallGlance(glance: glance, recent: state.recent).padding(16).frame(width: 158, height: 158)
                            .background(Palette.surface, in: RoundedRectangle(cornerRadius: 22))
                        VStack(alignment: .leading, spacing: 12) {
                            WideGlance(glance: glance, recent: state.recent, person: "Deniz Örnek").frame(height: 84).padding(16).frame(width: 340)
                                .background(Palette.surface, in: RoundedRectangle(cornerRadius: 22))
                            LargeGlance(glance: glance, person: "Deniz Örnek", loop: state.loopLine).frame(height: 84).padding(16).frame(width: 340)
                                .background(Palette.surface, in: RoundedRectangle(cornerRadius: 22))
                            HStack {
                                WideGlance(glance: glance, recent: state.recent, loop: state.loopLine).frame(height: 84).padding(8).frame(width: 220)
                                SmallActivity(glance: glance, loop: state.loopLine).frame(width: 150, height: 72)
                            }
                            .background(Palette.surface, in: RoundedRectangle(cornerRadius: 22))
                            HStack {
                                HStack { CompactValue(glance: glance); Spacer(); CompactClock(glance: glance) }
                                    .padding(.horizontal, 10).frame(width: 230, height: 37)
                                MinimalValue(glance: glance).frame(width: 37, height: 37)
                            }
                            .foregroundStyle(.white).background(.black, in: Capsule())
                        }
                    }
                }
            }
            .padding().foregroundStyle(Palette.text).background(Palette.background).environment(\.colorScheme, scheme)
        }
        try attach(sheet(.light), "disarida-cizim")
        try attach(sheet(.dark), "disarida-koyu")
    }

    private func attach(_ sheet: some View, _ name: String) throws {
        let renderer = ImageRenderer(content: sheet)
        renderer.scale = 3
        let attachment = XCTAttachment(image: try XCTUnwrap(renderer.uiImage))
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }
}
