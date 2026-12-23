import BakimCore
import Foundation
import Security

/// Seçilen kaynağın girişini iOS anahtar zincirinde tutar. Yedeklere ve başka cihazlara taşınmaz.
enum CredentialStore {
    struct Failure: Error {}

    private static var query: [CFString: Any] {
        [kSecClass: kSecClassGenericPassword, kSecAttrService: "org.bakimgunlugu.source", kSecAttrAccount: "login"]
    }

    static func load() -> SourceLogin? {
        var result: CFTypeRef?
        let request = query.merging([kSecReturnData: true, kSecMatchLimit: kSecMatchLimitOne]) { $1 }
        guard SecItemCopyMatching(request as CFDictionary, &result) == errSecSuccess, let data = result as? Data else { return nil }
        return try? JSONDecoder().decode(SourceLogin.self, from: data)
    }

    static func save(_ credentials: SourceLogin) throws {
        try delete()
        let item = query.merging([
            kSecValueData: try JSONEncoder().encode(credentials),
            kSecAttrAccessible: kSecAttrAccessibleWhenUnlockedThisDeviceOnly,
        ]) { $1 }
        guard SecItemAdd(item as CFDictionary, nil) == errSecSuccess else { throw Failure() }
    }

    static func delete() throws {
        let status = SecItemDelete(query as CFDictionary)
        guard status == errSecSuccess || status == errSecItemNotFound else { throw Failure() }
    }
}
