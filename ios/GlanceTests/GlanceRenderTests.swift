import BakimCore
import CoreText
import SwiftUI
import XCTest

/// Kilit ekranı görünümlerini gerçek bileşen boyutlarında çizer; görüntü CI çıktısına eklenir.
@MainActor
final class GlanceRenderTests: XCTestCase {
    override func setUp() async throws {
        // Test paketinin Info.plist'inde yazı tipi yoktur; uygulamada UIAppFonts yükler.
        for file in Bundle(for: Self.self).urls(forResourcesWithExtension: "ttf", subdirectory: nil) ?? [] {
            CTFontManagerRegisterFontsForURL(file as CFURL, .process, nil)
        }
    }

    override func tearDown() async throws { Design.use(.standard) }

    func testYaziTipleriVeTasarimOrnekleri() throws {
        for design in Design.allCases {
            for name in [design.font(.regular), design.font(.semibold), design.font(.bold), design.numberFont] {
                XCTAssertEqual(UIFont(name: name, size: 20)?.fontName, name)
            }
        }
        func row(_ scheme: ColorScheme) -> some View {
            HStack(spacing: 16) {
                ForEach(Design.allCases) { DesignPreview(design: $0).frame(width: 104, height: 148) }
                DropCharacter(mood: .alert, fill: .white, face: Palette.of(.lowCard, .damla), pupil: .white).frame(width: 60, height: 72)
                DropCharacter(mood: .unknown, fill: .gray, face: .white, pupil: .black).frame(width: 60, height: 72)
            }
            .padding().background(.gray.opacity(0.4)).environment(\.colorScheme, scheme)
        }
        try attach(VStack { row(.light); row(.dark) }, "tasarimlar")
    }

    /// Canlı ekranın üst bölümü: güncel, düşük, eski, ölçümsüz; açık ve koyu.
    func testCanliEkranUstBolumu() throws {
        defer { Design.use(.standard) }
        // 23 Aralık 2026 13:42 (Türkiye)
        let now = Date(timeIntervalSince1970: 1_798_022_520)
        func readings(_ last: Int, ago: Int) -> [GlucoseReading] {
            (0..<264).reversed().filter { !(60..<66).contains($0) }.map { step in
                let wave = Double(last) + 70 * sin(Double(step) / 22) + 20 * sin(Double(step) / 7)
                return GlucoseReading(time: now.addingTimeInterval(Double(-step * 300 - ago * 60)), mgdl: max(45, Int(wave)), trend: .slightUp)
            }
        }
        let facts = [LiveFact(kind: .carbs, name: "Karbonhidrat", value: "118 g"), LiveFact(kind: .bolus, name: "Bolus", value: "9,4 ünite")]
        let states: [(String, [GlucoseReading])] = [("guncel", readings(142, ago: 2)), ("dusuk", readings(62, ago: 2)), ("eski", readings(142, ago: 23)), ("bos", [])]
        for design in Design.allCases {
            Design.use(design)
            for (name, readings) in states {
                func hero(_ scheme: ColorScheme) -> some View {
                    LiveHero(source: "Dexcom · Deniz Örnek", readings: readings, facts: facts, missing: "Son 24 saatte ölçüm yok.", now: now, add: { _ in }, ask: {}) {
                        SquareButton(symbol: "arrow.clockwise", label: "Yenile") {}
                        SquareButton(symbol: "mic", label: "Sesli komut") {}
                        SquareButton(symbol: "slider.horizontal.3", label: "Ayarlar") {}
                    }
                    .frame(width: 390).environment(\.colorScheme, scheme)
                }
                try attach(HStack(alignment: .top, spacing: 12) { hero(.light); hero(.dark) }, "canli-\(design.rawValue)-\(name)")
            }
        }
    }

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
        for design in Design.allCases {
            Design.use(design)
            try attach(sheet(.light), "disarida-\(design.rawValue)")
            try attach(sheet(.dark), "disarida-\(design.rawValue)-koyu")
        }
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
