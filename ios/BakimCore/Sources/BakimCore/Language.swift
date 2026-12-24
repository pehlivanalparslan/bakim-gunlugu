import Foundation
import Observation

/// `decimal` yalnız gösterimde kullanılır; girişte virgül de nokta da kabul edilir.
public struct LanguageChoice: Decodable, Equatable, Sendable, Identifiable {
    public let code, name, decimal: String
    public var id: String { code }
    static let turkish = LanguageChoice(code: "tr", name: "Türkçe", decimal: ",")
}

/// Uygulamanın dili. Türkçe metin anahtardır; çeviriler contract/i18n içindedir ve sunucu, web, Android aynı dosyayı okur.
public enum Language {
    private struct Current: Sendable {
        var choice = LanguageChoice.turkish
        var texts: [String: String] = [:]
    }

    /// Metin okuyan her ekran dil değişince kendiliğinden yeniden çizilir.
    private final class Reader: Observable { var texts: Void { () } }
    nonisolated(unsafe) private static let reader = Reader()
    private static let registrar = ObservationRegistrar()

    private static let lock = NSLock()
    nonisolated(unsafe) private static var stored = Current()
    private static var current: Current {
        registrar.access(reader, keyPath: \.texts)
        return lock.withLock { stored }
    }

    public static var code: String { current.choice.code }
    public static var decimal: String { current.choice.decimal }
    /// Bölge Türkiye kalır: 24 saatlik saat, pazartesi başlayan hafta.
    public static var locale: Locale { Locale(identifier: "\(code)_TR") }
    /// Sunucunun yazdığı metinler de aynı dilde gelsin; Türkçede gönderilmez.
    static var header: String? { code == LanguageChoice.turkish.code ? nil : code }

    /// Dosyalar uygulamanın ve bileşenin kendi paketindedir.
    public static func choices(in bundle: Bundle = .main) -> [LanguageChoice] {
        choices(at: bundle.url(forResource: "languages", withExtension: "json"))
    }

    /// Bilinmeyen dilde ve dosya okunamazsa Türkçeye döner.
    public static func use(_ code: String, in bundle: Bundle = .main) {
        use(choices(in: bundle).first { $0.code == code }, at: bundle.url(forResource: code, withExtension: "json"))
    }

    static func choices(at url: URL?) -> [LanguageChoice] { read(url) ?? [.turkish] }

    static func use(_ choice: LanguageChoice?, at url: URL?) {
        var next = Current()
        if let choice, choice != .turkish, let texts: [String: String] = read(url) { next = Current(choice: choice, texts: texts) }
        registrar.withMutation(of: reader, keyPath: \.texts) { lock.withLock { stored = next } }
    }

    private static func read<Value: Decodable>(_ url: URL?) -> Value? {
        url.flatMap { try? Data(contentsOf: $0) }.flatMap { try? JSONDecoder().decode(Value.self, from: $0) }
    }

    static func text(_ key: String) -> String { current.texts[key] ?? key }
}

/// Çevirisi olmayan metin, yarım kalmasın diye bütünüyle Türkçe gösterilir.
public func tr(_ text: String, _ values: Any...) -> String {
    var rest = Substring(Language.text(text))
    var result = ""
    while let open = rest.firstIndex(of: "{"), let close = rest[open...].firstIndex(of: "}") {
        result += rest[..<open]
        let parts = rest[rest.index(after: open)..<close].split(separator: "|", omittingEmptySubsequences: false)
        if let index = Int(parts[0]), values.indices.contains(index), parts.count == 1 || parts.count == 3 {
            let value = "\(values[index])"
            result += parts.count == 1 ? value : String(value == "1" ? parts[1] : parts[2])
        } else {
            result += rest[open...close]
        }
        rest = rest[rest.index(after: close)...]
    }
    return result + rest
}
