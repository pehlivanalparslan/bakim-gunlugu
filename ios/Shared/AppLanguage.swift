import BakimCore
import Foundation
import Security

/// Kişinin seçtiği dil. Seçilmediyse Türkçedir; telefonun dili değiştirmez. Uygulama ile kilit ekranı bileşeni aynı kaydı okur.
enum AppLanguage {
    /// Bileşen telefon kilitliyken de okur.
    private static var item: KeychainItem<String> { KeychainItem(service: "org.bakimgunlugu.language", accessible: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly) }

    /// Açılışta ve bileşen her çizildiğinde çağrılır; dil aynıysa dosya yeniden okunmaz.
    static func restore() {
        let code = item.load() ?? "tr"
        if code != Language.code { Language.use(code) }
    }

    static func save(_ code: String) throws { try item.save(code) }
}
