import BakimCore
import Security

/// Kişisel günlüğün adresi, güvenlik kodu ve isteğe bağlı şifresi. Yalnız telefonun kilidi açıkken okunur.
struct DiaryKeychain: DiaryStore {
    private let item = KeychainItem<DiaryLogin>(service: "org.bakimgunlugu.diary",
                                                accessible: kSecAttrAccessibleWhenUnlockedThisDeviceOnly)

    func load() -> DiaryLogin? { item.load() }
    func save(_ login: DiaryLogin) throws { try item.save(login) }
    func delete() throws { try item.delete() }
}
