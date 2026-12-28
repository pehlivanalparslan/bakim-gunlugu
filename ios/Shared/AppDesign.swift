import BakimCore
import Foundation
import Security

/// Kişinin seçtiği görünüm. Uygulama ile kilit ekranı bileşeni aynı kaydı okur; sağlık verisi içermez.
enum AppDesign {
    /// Bileşen telefon kilitliyken de okur.
    private static var item: KeychainItem<String> { KeychainItem(service: "org.bakimgunlugu.design", accessible: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly) }

    /// Açılışta ve bileşen her çizildiğinde çağrılır.
    static func restore() {
        #if DEBUG
        // Arayüz testleri aynı adımları her görünümde dener.
        if let name = ProcessInfo.processInfo.environment["DESIGN"] {
            Design.use(.named(name))
            return
        }
        #endif
        let saved = Design.named(item.load())
        if saved != Design.current { Design.use(saved) }
    }

    static func save(_ design: Design) throws { try item.save(design.rawValue) }
}
