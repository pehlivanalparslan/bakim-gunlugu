import SwiftUI

/// Erişilebilirlik seçimleri. Yalnız bu telefonda saklanır; sağlık verisi içermez.
struct EasePrefs: Codable, Equatable {
    var text = 100
    var contrast = false
    var big = false
    var speak = false

    static let sizes = [100, 125, 150, 175]
}

@MainActor @Observable
final class Ease {
    static let shared = Ease()
    private static let key = "erisilebilirlik"

    var prefs: EasePrefs {
        didSet {
            #if DEBUG
            // Arayüz testinin seçimi sonraki testlere kalmasın.
            if ProcessInfo.processInfo.environment["VOICE_TEST"] != nil { return }
            #endif
            UserDefaults.standard.set(try? JSONEncoder().encode(prefs), forKey: Self.key)
        }
    }

    private init() {
        prefs = UserDefaults.standard.data(forKey: Self.key).flatMap { try? JSONDecoder().decode(EasePrefs.self, from: $0) } ?? EasePrefs()
    }
}

/// Seçimleri pencereye uygular; böylece açılan bütün ekranlar ve sistemin seçicileri de uyar.
struct EaseApplier: UIViewRepresentable {
    let prefs: EasePrefs

    func makeUIView(context: Context) -> Probe { Probe() }
    func updateUIView(_ view: Probe, context: Context) {
        view.prefs = prefs
        view.apply()
    }

    final class Probe: UIView {
        var prefs = EasePrefs()

        override init(frame: CGRect) {
            super.init(frame: frame)
            isUserInteractionEnabled = false
            isAccessibilityElement = false
            NotificationCenter.default.addObserver(self, selector: #selector(apply), name: UIContentSizeCategory.didChangeNotification, object: nil)
        }

        required init?(coder: NSCoder) { fatalError("kullanılmaz") }

        override func didMoveToWindow() {
            super.didMoveToWindow()
            apply()
        }

        @objc func apply() {
            guard let window else { return }
            if prefs.text == 100 {
                window.traitOverrides.remove(UITraitPreferredContentSizeCategory.self)
            } else {
                window.traitOverrides.preferredContentSizeCategory = Self.larger(UIApplication.shared.preferredContentSizeCategory, prefs.text)
            }
            // Seçim kapalıyken telefonun "Kontrastı Artır" ayarı geçerli kalır.
            if prefs.contrast {
                window.traitOverrides.accessibilityContrast = .high
            } else {
                window.traitOverrides.remove(UITraitAccessibilityContrast.self)
            }
        }

        /// Telefonun kendi yazı boyutunun üstüne eklenir.
        private static func larger(_ system: UIContentSizeCategory, _ percent: Int) -> UIContentSizeCategory {
            let all: [UIContentSizeCategory] = [
                .extraSmall, .small, .medium, .large, .extraLarge, .extraExtraLarge, .extraExtraExtraLarge, .accessibilityMedium, .accessibilityLarge,
                .accessibilityExtraLarge, .accessibilityExtraExtraLarge, .accessibilityExtraExtraExtraLarge,
            ]
            let steps = percent == 125 ? 2 : percent == 150 ? 4 : 5
            return all[min((all.firstIndex(of: system) ?? 3) + steps, all.count - 1)]
        }
    }
}
