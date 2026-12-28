import Foundation
import Testing
@testable import BakimCore

private struct DesignFile: Decodable {
    struct Pair: Decodable { let light, dark: String }
    struct Look: Decodable {
        let color, highContrast: [String: Pair]
        let radius: [String: Double]
        let font: [String: String]
    }
    let designs: [String: Look]
}

private let designFolder = URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../../../../design").standardized

private func file() throws -> DesignFile {
    try JSONDecoder().decode(DesignFile.self, from: Data(contentsOf: designFolder.appendingPathComponent("designs.json")))
}

private func hex(_ value: UInt32) -> String { "#" + String(format: "%06X", value) }

@Test(arguments: Design.allCases) func gorunumDegerleriOrtakDosyaylaAynidir(design: Design) throws {
    let look = try #require(try file().designs[design.rawValue])
    #expect(Set(look.color.keys) == Set(ColorName.allCases.map(\.rawValue)))
    #expect(Set(look.highContrast.keys) == Set(ColorName.allCases.map(\.rawValue)))
    for name in ColorName.allCases {
        let shade = design.shade(name)
        #expect(hex(shade.light) == look.color[name.rawValue]?.light, "\(name)")
        #expect(hex(shade.dark) == look.color[name.rawValue]?.dark, "\(name)")
        #expect(hex(shade.highLight) == look.highContrast[name.rawValue]?.light, "\(name)")
        #expect(hex(shade.highDark) == look.highContrast[name.rawValue]?.dark, "\(name)")
    }
    let radius = design.radius
    #expect(look.radius == ["card": radius.card, "row": radius.row, "button": radius.button, "control": radius.control, "icon": radius.icon])
    #expect(design.font(.regular) == "\(try #require(look.font["text"]))-Regular")
    #expect(design.numberFont == "\(try #require(look.font["display"]))-Bold")
}

@Test(arguments: Design.allCases) func yaziTipiDosyalariVar(design: Design) {
    for name in [design.font(.regular), design.font(.semibold), design.font(.bold), design.numberFont] {
        #expect(FileManager.default.fileExists(atPath: designFolder.appendingPathComponent("fonts/\(name).ttf").path), "\(name)")
    }
}

private func contrast(_ a: UInt32, _ b: UInt32) -> Double {
    func light(_ value: UInt32) -> Double {
        let parts = [16, 8, 0].map { shift -> Double in
            let part = Double(value >> UInt32(shift) & 0xFF) / 255
            return part <= 0.04045 ? part / 12.92 : pow((part + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * parts[0] + 0.7152 * parts[1] + 0.0722 * parts[2]
    }
    let (first, second) = (light(a), light(b))
    return (max(first, second) + 0.05) / (min(first, second) + 0.05)
}

/// Yazı en az 4,5:1, işaret en az 3:1; yüksek karşıtlıkta ana yazılar 7:1.
@Test(arguments: Design.allCases) func yazilarHerGorunumdeOkunur(design: Design) {
    let words: [(ColorName, [ColorName])] = [
        (.text, [.background, .surface, .accentSoft, .glucoseBand, .segmentTrack, .segmentSelected, .blockA, .blockB, .blockC]),
        (.textMuted, [.background, .surface, .accentSoft, .segmentTrack]), (.accent, [.background, .surface, .accentSoft]),
        (.onAccent, [.accent]), (.noticeText, [.noticeBackground]), (.onSky, [.sky]), (.onSkyMuted, [.sky]),
        (.onGround, [.ground, .groundButton]), (.onGroundMuted, [.ground]), (.onAdd, [.add]), (.onLow, [.lowCard, .lowDeep]),
        (.onStale, [.staleCard]), (.onBlockD, [.blockD]),
    ]
    let marks: [(ColorName, [ColorName])] = [
        (.glucose, [.surface, .accentSoft, .glucoseBand]), (.insulin, [.surface, .insulinSoft]), (.meal, [.surface, .mealSoft]),
        (.curve, [design == .ufuk ? .ground : .ridge]),
    ]
    for dark in [false, true] {
        for high in [false, true] {
            func check(_ pairs: [(ColorName, [ColorName])], _ least: Double) {
                for (front, backs) in pairs {
                    for back in backs {
                        let ratio = contrast(design.shade(front).value(dark: dark, high: high), design.shade(back).value(dark: dark, high: high))
                        #expect(ratio >= least, "\(front) / \(back), koyu \(dark), karşıtlık \(high): \(ratio)")
                    }
                }
            }
            check(words, 4.5)
            check(marks, 3)
            if high { check([(.text, [.background, .surface]), (.textMuted, [.background, .surface]), (.accent, [.background, .surface]), (.onSky, [.sky])], 7) }
        }
    }
}

@Test func taninmayanSecimVarsayilanaDoner() {
    #expect(Design.named(nil) == .ufuk)
    #expect(Design.named("baska") == .ufuk)
    #expect(Design.named("damla") == .damla)
}
