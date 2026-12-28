import BakimCore
import Foundation
import Security

/// Kişinin günlükte belirlediği aralık. Canlı ekran günlük açılmadan, kilit ekranı bileşeni uygulama çalışmadan da aynı aralıkla çizer.
enum AppLimits {
    /// Bileşen telefon kilitliyken de okur.
    private static var item: KeychainItem<GlucoseLimits> { KeychainItem(service: "org.bakimgunlugu.limits", accessible: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly) }

    static func restore() {
        let saved = item.load() ?? .general
        if saved != GlucoseLimits.current { GlucoseLimits.use(saved) }
    }

    /// Kaydedilemezse bu açılışta yine doğru aralık kullanılır; sonraki günlük yanıtı yeniden dener.
    static func save(_ limits: GlucoseLimits) {
        try? item.save(limits)
        GlucoseLimits.use(limits)
    }
}
