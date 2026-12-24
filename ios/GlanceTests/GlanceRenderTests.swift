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
        let renderer = ImageRenderer(content: sheet)
        renderer.scale = 3
        let attachment = XCTAttachment(image: try XCTUnwrap(renderer.uiImage))
        attachment.name = "kilit"
        attachment.lifetime = .keepAlways
        add(attachment)
    }
}
