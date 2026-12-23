import BakimCore
import Foundation
import Security

/// Seçilen kaynağın girişini ve son ölçümü iOS anahtar zincirinde tutar. Yedeklere ve başka cihazlara taşınmaz.
/// Uygulama ile kilit ekranı bileşeni, yetkilerindeki tek ortak anahtar zinciri grubu üzerinden aynı kaydı görür.
enum CredentialStore {
    struct Failure: Error {}

    private static var query: [CFString: Any] {
        [kSecClass: kSecClassGenericPassword, kSecAttrService: "org.bakimgunlugu.source", kSecAttrAccount: "login"]
    }

    static func load() -> SavedSource? {
        var result: CFTypeRef?
        let request = query.merging([kSecReturnData: true, kSecMatchLimit: kSecMatchLimitOne]) { $1 }
        guard SecItemCopyMatching(request as CFDictionary, &result) == errSecSuccess, let data = result as? Data else { return nil }
        return try? JSONDecoder().decode(SavedSource.self, from: data)
    }

    static func save(_ saved: SavedSource) throws {
        try delete()
        let item = query.merging([
            kSecValueData: try JSONEncoder().encode(saved),
            // Bileşen telefon kilitliyken de okur; bu yüzden "yalnız kilit açıkken" seçilemez.
            kSecAttrAccessible: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
        ]) { $1 }
        guard SecItemAdd(item as CFDictionary, nil) == errSecSuccess else { throw Failure() }
    }

    /// Yalnız kayıt hâlâ aynı girişe aitse değiştirir; silinen veya değişen girişi geri getirmez.
    static func update(_ login: SourceLogin, _ change: (inout SavedSource) -> Void) {
        guard var saved = load(), saved.login == login else { return }
        change(&saved)
        guard let data = try? JSONEncoder().encode(saved) else { return }
        SecItemUpdate(query as CFDictionary, [kSecValueData: data] as CFDictionary)
    }

    static func delete() throws {
        let status = SecItemDelete(query as CFDictionary)
        guard status == errSecSuccess || status == errSecItemNotFound else { throw Failure() }
    }
}
