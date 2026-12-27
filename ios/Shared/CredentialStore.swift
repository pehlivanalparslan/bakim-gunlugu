import BakimCore
import Foundation
import Security

/// iOS anahtar zincirinde tek kayıt. Yedeklere ve başka cihazlara taşınmaz.
struct KeychainItem<Value: Codable> {
    struct Failure: Error {}

    let service: String
    /// ThisDeviceOnly ile bitenlerden biri.
    let accessible: CFString

    private var query: [CFString: Any] {
        [kSecClass: kSecClassGenericPassword, kSecAttrService: service, kSecAttrAccount: "login"]
    }

    func load() -> Value? {
        var result: CFTypeRef?
        let request = query.merging([kSecReturnData: true, kSecMatchLimit: kSecMatchLimitOne]) { $1 }
        guard SecItemCopyMatching(request as CFDictionary, &result) == errSecSuccess, let data = result as? Data else { return nil }
        return try? JSONDecoder().decode(Value.self, from: data)
    }

    func save(_ value: Value) throws {
        try delete()
        let item = query.merging([kSecValueData: try JSONEncoder().encode(value), kSecAttrAccessible: accessible]) { $1 }
        guard SecItemAdd(item as CFDictionary, nil) == errSecSuccess else { throw Failure() }
    }

    @discardableResult
    func update(_ value: Value) -> Bool {
        guard let data = try? JSONEncoder().encode(value) else { return false }
        return SecItemUpdate(query as CFDictionary, [kSecValueData: data] as CFDictionary) == errSecSuccess
    }

    func delete() throws {
        let status = SecItemDelete(query as CFDictionary)
        guard status == errSecSuccess || status == errSecItemNotFound else { throw Failure() }
    }
}

/// Pompanın girişi. Yalnız uygulama açıkken okunur; sensörün kaydından ayrıdır.
struct PumpKeychain: SourceStore {
    private var item: KeychainItem<SavedSource> {
        KeychainItem(service: "org.bakimgunlugu.pump", accessible: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)
    }

    func load() -> SavedSource? { item.load() }
    func save(_ saved: SavedSource) throws { try item.save(saved) }
    func delete() throws { try item.delete() }
}

/// Seçilen kaynağın girişi ve son ölçüm. Uygulama ile kilit ekranı bileşeni, yetkilerindeki tek ortak anahtar
/// zinciri grubu üzerinden aynı kaydı görür.
enum CredentialStore {
    /// Değiştirilecek kayıt yok veya yazılamadı.
    struct Missing: Error {}

    /// Bileşen telefon kilitliyken de okur; bu yüzden "yalnız kilit açıkken" seçilemez.
    private static var item: KeychainItem<SavedSource> {
        KeychainItem(service: "org.bakimgunlugu.source", accessible: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)
    }

    static func load() -> SavedSource? { item.load() }
    static func save(_ saved: SavedSource) throws { try item.save(saved) }
    static func delete() throws { try item.delete() }

    /// Yalnız kayıt hâlâ aynı girişe aitse değiştirir; silinen veya değişen girişi geri getirmez.
    @discardableResult
    static func update(_ login: SourceLogin, _ change: (inout SavedSource) -> Void) -> Bool {
        guard var saved = load(), saved.login == login else { return false }
        change(&saved)
        return item.update(saved)
    }
}
