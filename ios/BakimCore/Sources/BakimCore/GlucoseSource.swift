import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

// Ekran yalnız bu dosyadaki tipleri bilir. Yeni sağlayıcı için: Vendor ve SourceLogin'e birer seçenek,
// GlucoseSource'u uygulayan bir istemci ve giriş formunda alanları eklenir. Kaynak insülin de veriyorsa
// istemci InsulinSource'u da uygular (Insulin.swift).

public enum Vendor: String, CaseIterable, Codable, Sendable {
    case dexcom, libre, eversense, medtrum, twiist, tandem, glooko, nightscout, health

    public var title: String {
        switch self {
        case .dexcom: "Dexcom"
        case .libre: "FreeStyle Libre"
        case .eversense: "Eversense"
        case .medtrum: "Medtrum"
        case .twiist: "twiist"
        case .tandem: "Tandem"
        case .glooko: "Glooko"
        case .nightscout: "Nightscout"
        case .health: tr("Apple Sağlık")
        }
    }

    /// Hesabın kullanıldığı uygulama; iletilerde bu ad yazar.
    public var app: String {
        switch self {
        case .libre: "LibreLinkUp"
        case .eversense: "Eversense NOW"
        case .medtrum: "EasyFollow"
        case .twiist: "twiist insiight"
        case .tandem: "Tandem Source"
        case .dexcom, .glooko, .nightscout, .health: title
        }
    }

    /// Kaynak listesinde adın altında yazan kısa açıklama.
    public var via: String { untried ? tr("{0} · henüz denenmedi", account) : account }

    private var account: String {
        switch self {
        case .dexcom: tr("G7 dahil, Dexcom hesabıyla")
        case .libre: tr("LibreLinkUp hesabıyla")
        case .eversense: tr("Eversense NOW hesabıyla")
        case .medtrum: tr("EasyFollow hesabıyla")
        case .twiist: tr("twiist insiight hesabıyla")
        case .tandem: tr("Tandem Source hesabıyla, canlı değil")
        case .glooko: tr("Glooko hesabıyla, canlı değil")
        case .nightscout: tr("Kendi sitenizden")
        case .health: tr("Bu iPhone'daki başka bir uygulamadan")
        }
    }

    /// Bağlantı ekranında başlığın altında yazan, hangi hesabın girileceği.
    public var intro: String {
        switch self {
        case .dexcom: tr("Sensörü takan kişinin Dexcom hesabını girin; Follow hesabı olmaz.")
        case .libre: tr("Takip uygulaması LibreLinkUp'ın hesabını girin.")
        case .eversense: tr("Takip uygulaması Eversense NOW'ın hesabını girin.")
        case .medtrum: tr("Takip uygulaması EasyFollow'un hesabını girin.")
        case .twiist: tr("Takip uygulaması twiist insiight'ın hesabını girin.")
        case .tandem: tr("Pompayı kullanan kişinin Tandem Source hesabını girin.")
        case .glooko: tr("Pompayı veya sensörü kullanan kişinin Glooko hesabını girin.")
        case .nightscout: tr("Kendi Nightscout sitenizin adresini girin.")
        case .health: tr("Loop, Trio, xDrip4iOS veya sensör uygulaması bu iPhone'da Sağlık'a kayıt yazıyorsa oradan okunur. Hesap veya şifre gerekmez.")
        }
    }

    public var loginNote: String {
        switch self {
        case .dexcom: tr("Telefon numarasıyla açılan hesapta numarayı ülke koduyla yazın (+90…). Bu, Dexcom'un resmi bağlantısı değildir; haber verilmeden çalışmaz hale gelebilir.")
        case .libre: tr("Sensörü takan kişi, Libre uygulamasından bu hesaba davet göndermiş ve davet kabul edilmiş olmalı. Şifreniz saklanmaz. Bu, Abbott'un resmi bağlantısı değildir; haber verilmeden çalışmaz hale gelebilir.")
        case .eversense: tr("Sensörü takan kişi bu hesaba davet göndermiş ve davet kabul edilmiş olmalı. Şifre üç kez yanlış girilirse Eversense hesabı 30 dakika kilitler. Bu, Eversense'in resmi bağlantısı değildir; haber verilmeden çalışmaz hale gelebilir.")
        case .medtrum: tr("Sensörü takan kişi, Medtrum uygulamasından bu hesaba takip izni vermiş olmalı. Bu, Medtrum'un resmi bağlantısı değildir; haber verilmeden çalışmaz hale gelebilir.")
        case .twiist: tr("Pompayı kullanan kişi verisini bu hesapla paylaşmış olmalı. Yalnız şeker değeri okunur, insülin okunmaz. Bu, twiist'in resmi bağlantısı değildir; haber verilmeden çalışmaz hale gelebilir.")
        case .tandem: tr("Tandem canlı değer vermez: pompanın verisi yaklaşık saatte bir yüklenir. Pompanın saati bu telefonun saatiyle aynı olmalı. Bu, Tandem'in resmi bağlantısı değildir; haber verilmeden çalışmaz hale gelebilir.")
        case .glooko: tr("Glooko canlı değildir: Omnipod 5 kayıtları en az 30 dakika geç gelir, diğer cihazlar yalnız Glooko'ya yüklenince. İki adımlı doğrulaması açık hesapla bağlanılamaz. Pompanın saati bu telefonun saatiyle aynı olmalı. Bu, Glooko'nun resmi bağlantısı değildir; haber verilmeden çalışmaz hale gelebilir.")
        case .nightscout: tr("Site herkese açık değilse okuma yetkili (readable) bir erişim anahtarı gerekir.")
        case .health: [tr("iOS izin sorunca şeker ve insülin okumayı açın, sonra kayıtları yazan uygulamayı seçin."), tr("Dexcom uygulaması şekeri Sağlık'a 3 saat geç yazar; canlı değer için Dexcom hesabını seçin."), tr("Son dozlar birkaç dakika geç yazıldığı için doz hesabı çoğu zaman yapılmaz. Kalemle yapılan uzun etkili doz okunmaz.")].joined(separator: "\n\n")
        }
    }

    public var emptyNote: String {
        switch self {
        case .dexcom: tr("Dexcom uygulamasında Paylaşım'ın açık ve en az bir takipçi ekli olduğunu kontrol edin.")
        case .tandem: tr("Pompanın telefon uygulamasının veri yüklediğini ve ölçümlerin Tandem Source sitesinde göründüğünü kontrol edin.")
        case .libre, .eversense, .medtrum, .twiist: tr("Sensörü takan kişinin telefonunun internete bağlı olduğunu ve {0} uygulamasında değerin göründüğünü kontrol edin.", app)
        case .glooko: tr("Cihazın Glooko'ya veri yüklediğini ve kayıtların my.glooko.com sitesinde göründüğünü kontrol edin.")
        case .nightscout: tr("Nightscout sitenize veri gelip gelmediğini kontrol edin.")
        case .health: tr("Uygulamanın Sağlık'a yazmaya devam ettiğini ve Sağlık uygulamasında Bakım Günlüğü'ne okuma izni verildiğini kontrol edin.")
        }
    }

    /// Kaynağın verdiği ve ekranda gösterilen geçmiş.
    public var historyHours: Int { self == .libre ? 12 : 24 }

    /// Kişinin seçebileceği bölgeler; tek adres varsa boştur.
    public var regions: [DexcomRegion] {
        switch self {
        case .dexcom: DexcomRegion.allCases
        case .eversense, .tandem: [.outsideUS, .us]
        case .libre, .medtrum, .twiist, .glooko, .nightscout, .health: []
        }
    }

    /// Gerçek bir hesapla hiç denenmedi; bağlantı ekranında yazar. Denendikten sonra kaldırılır.
    var untried: Bool { [.eversense, .medtrum, .twiist, .tandem, .glooko, .health].contains(self) }

    /// Şeker bu kaynaktan alınınca düşük şeker uyarısını geciktiren kural; küçük yazıda kalmasın diye uyarı kutusunda yazar.
    var lateAlertNote: String? {
        switch self {
        case .tandem: tr("Değer çoğu zaman \"Güncel değil\" görünür ve düşük şeker uyarısı zamanında gelmez; canlı takip için sensörün kendi kaynağını seçin.")
        case .glooko: tr("Düşük şeker uyarısı buradan zamanında gelmez; canlı takip için sensörün kendi kaynağını seçin.")
        case .health: tr("Telefon kilitliyken Sağlık okunamaz: kilit ekranındaki değer eskiyebilir, düşük şeker uyarısı geç gelir.")
        case .dexcom, .libre, .eversense, .medtrum, .twiist, .nightscout: nil
        }
    }

    /// Bağlantı ekranındaki uyarı kutusu.
    public func warnings(forPump: Bool) -> [String] {
        (forPump ? [untriedPumpNote] : [lateAlertNote, untriedNote]).compactMap { $0 }
    }

    var untriedNote: String? {
        untried ? tr("Bu bağlantı gerçek verilerle henüz denenmedi. İlk kullanımda değeri, saati ve yönü sensörün kendi uygulamasıyla karşılaştırın; farklıysa bu bağlantıyı kullanmayın.") : nil
    }

    /// Pompa bağlantısında karşılaştırılacak olan dozdur, şeker değil.
    var untriedPumpNote: String? {
        untried ? tr("Bu bağlantı gerçek verilerle henüz denenmedi. İlk kullanımda dozları ve saatlerini pompanın ekranıyla karşılaştırın; farklıysa bu bağlantıyı kullanmayın.") : nil
    }

    /// Pompa bağlantısı olarak da seçilebilir; istemcisi InsulinSource'tur.
    public var givesInsulin: Bool { [.tandem, .glooko, .nightscout, .health].contains(self) }

    /// Programlı (temel) bazalı da verir; ötekilerde yalnız geçici bazal vardır.
    public var givesAllBasal: Bool { [.tandem, .glooko, .health].contains(self) }

    /// Hesap başkalarını takip eder; ad yazılmazsa hizmetteki ad kullanılır.
    public var asksPerson: Bool { [.libre, .eversense, .medtrum, .twiist].contains(self) }

    /// Kişisel günlüğün sunucusu bu kaynağı okuyabilir. Ötekilerin girişi sunucuya hiç gönderilmez.
    public var updatesRemotely: Bool { [.dexcom, .libre, .nightscout].contains(self) }
}

/// Kullanıcının seçtiği kaynak ve giriş bilgisi. Telefonun, kişi açarsa Apple Watch’ın anahtar zincirinde de saklanır.
public enum SourceLogin: Codable, Equatable, Sendable {
    case dexcom(DexcomCredentials)
    case libre(LibreLogin)
    case account(AccountLogin)
    case nightscout(NightscoutLogin)
    case health(HealthLogin)

    public var vendor: Vendor {
        switch self {
        case .dexcom: .dexcom
        case .libre: .libre
        case .account(let login): login.vendor
        case .nightscout: .nightscout
        case .health: .health
        }
    }

    /// Ekranda görünen hesap adı; şifre veya anahtar içermez.
    public var account: String {
        switch self {
        case .dexcom(let login): login.username
        case .libre(let login): login.email
        case .account(let login): login.email
        case .nightscout(let login): login.site.host() ?? ""
        case .health(let login): login.app
        }
    }

    /// Bir hesap birden çok kişiyi takip edebiliyorsa değerin kime ait olduğu; ekranda değerin yanında yazılır.
    public var person: String? {
        switch self {
        case .libre(let login): login.person
        case .account(let login): login.person
        case .health: nil
        case .dexcom, .nightscout: nil
        }
    }

    /// Aynı hesaptaki kişileri ayırır.
    public var personId: String? {
        switch self {
        case .libre(let login): login.patientId.uuidString
        case .account(let login): login.personId
        case .health(let login): login.bundle
        case .dexcom, .nightscout: nil
        }
    }

    /// Adresler yalnız arayüz testleri içindir.
    public func makeSource(dexcomURL: URL? = nil, nightscoutURL: URL? = nil) -> any GlucoseSource {
        switch self {
        case .dexcom(let login): DexcomShareClient(credentials: login, baseURL: dexcomURL)
        case .libre(let login): LibreLinkUpClient(login: login)
        case .account(let login): login.makeSource()
        case .nightscout(let login): NightscoutClient(login: login, baseURL: nightscoutURL)
        // Uygulama kendi okuyucusunu verir (LiveModel.makeClient).
        case .health(let login): login.makeSource(NoHealthRecords())
        }
    }
}

public protocol GlucoseSource: AnyObject, Sendable {
    /// Son `minutes` dakikanın ölçümleri, eskiden yeniye. Hatalar SourceError'a çevrilir.
    func readings(minutes: Int) async throws -> [GlucoseReading]
}

public enum SourceError: String, Error, Codable, Sendable {
    /// Hesap kilitlenmesin diye kendiliğinden yeniden denenmez.
    case badLogin
    case locked
    /// Saklanan oturum artık geçerli değil.
    case sessionEnded
    /// Kişinin sağlayıcının kendi uygulamasında onay vermesi gerekiyor.
    case actionNeeded
    /// Hesap kimseyi takip etmiyor.
    case noPerson
    case offline
    /// Beklenmeyen yanıt: hizmet değişmiş veya geçici olarak bozuk olabilir.
    case serviceChanged
    /// Pompanın saati telefonunkiyle uyuşmuyor; ölçümün saati bilinemez, değer gösterilmez.
    case pumpClock

    /// Doğruysa sorgulama durur; kişinin yeniden giriş yapması gerekir.
    public var needsSignIn: Bool {
        switch self {
        case .badLogin, .locked, .sessionEnded, .actionNeeded, .noPerson: true
        case .offline, .serviceChanged, .pumpClock: false
        }
    }

    public func text(_ vendor: Vendor) -> String {
        switch self {
        case .badLogin: tr("{0} girişi kabul etmedi. Bilgileri kontrol edin.", vendor.title)
        case .locked: tr("Çok fazla hatalı deneme yapıldı. {0} girişi bir süre kapattı; daha sonra yeniden deneyin.", vendor.title)
        case .sessionEnded: tr("{0} oturumu sona erdi. Yeniden giriş yapın.", vendor.title)
        case .actionNeeded: tr("Hesabınızda bekleyen bir onay var. {0} uygulamasını açıp onaylayın, sonra yeniden giriş yapın.", vendor.app)
        case .noPerson where vendor == .health: tr("Apple Sağlık'ta okunabilen kayıt bulunamadı. {0}", vendor.emptyNote)
        case .offline where vendor == .health: tr("Apple Sağlık şu an okunamıyor. Telefonun kilidini açıp yeniden deneyin.")
        case .noPerson: tr("Bu hesap henüz kimseyi takip etmiyor. Sensörü takan kişi {0} daveti göndermeli, siz de daveti kabul etmelisiniz.", vendor.app)
        case .offline: tr("{0} sunucusuna ulaşılamıyor. İnternet bağlantısını kontrol edin.", vendor.title)
        case .serviceChanged: tr("{0} beklenmeyen bir yanıt verdi. Güncel değer için sensörün kendi uygulamasına bakın.", vendor.title)
        case .pumpClock: tr("Pompanın saati bu telefonun saatiyle uyuşmuyor; ölçümlerin ne zaman yapıldığı bilinemiyor. Pompanın saatini düzeltin veya başka bir kaynak seçin.")
        }
    }
}

public struct GlucoseReading: Codable, Hashable, Sendable {
    public enum Trend: String, Codable, Sendable {
        case doubleUp, up, slightUp, flat, slightDown, down, doubleDown

        /// Dexcom ve Nightscout aynı yön adlarını kullanır. Hesaplanamayan yön nil olur.
        init?(name: String) {
            switch name {
            case "DoubleUp": self = .doubleUp
            case "SingleUp": self = .up
            case "FortyFiveUp": self = .slightUp
            case "Flat": self = .flat
            case "FortyFiveDown": self = .slightDown
            case "SingleDown": self = .down
            case "DoubleDown": self = .doubleDown
            default: return nil
            }
        }

        public var arrow: String {
            switch self {
            case .doubleUp: "↑↑"
            case .up: "↑"
            case .slightUp: "↗"
            case .flat: "→"
            case .slightDown: "↘"
            case .down: "↓"
            case .doubleDown: "↓↓"
            }
        }

        /// SF Symbols adları; hızlı değişimde iki ok yan yana durur.
        public var symbols: [String] {
            switch self {
            case .doubleUp: ["arrow.up", "arrow.up"]
            case .up: ["arrow.up"]
            case .slightUp: ["arrow.up.right"]
            case .flat: ["arrow.right"]
            case .slightDown: ["arrow.down.right"]
            case .down: ["arrow.down"]
            case .doubleDown: ["arrow.down", "arrow.down"]
            }
        }

        public var spoken: String {
            switch self {
            case .doubleUp: tr("çok hızlı yükseliyor")
            case .up: tr("hızlı yükseliyor")
            case .slightUp: tr("yükseliyor")
            case .flat: "sabit"
            case .slightDown: tr("düşüyor")
            case .down: tr("hızlı düşüyor")
            case .doubleDown: tr("çok hızlı düşüyor")
            }
        }
    }

    public let time: Date
    public let mgdl: Int
    public let trend: Trend?

    public init(time: Date, mgdl: Int, trend: Trend?) {
        self.time = time
        self.mgdl = mgdl
        self.trend = trend
    }

    /// Sensör 40–400 dışında sayı vermez; kaynaklar bu durumda 39 ve 401 gönderir.
    public var valueText: String {
        mgdl < 40 ? tr("DÜŞÜK (40 altı)") : mgdl > 400 ? tr("YÜKSEK (400 üstü)") : "\(mgdl) mg/dL"
    }

    public func ageMinutes(now: Date) -> Int { max(0, Int(now.timeIntervalSince(time) / 60)) }

    /// Dolu yaş noktası sayısı: her nokta 5 dakikadır, ölçüm eskidikçe boşalır.
    public func freshDots(now: Date) -> Int { isStale(now: now) ? 0 : max(1, 3 - ageMinutes(now: now) / 5) }

    /// 15 dakikadan eski ölçüm güncel sayılmaz. Gelecekteki saat, saat ayarının yanlış olduğunu gösterir.
    public func isStale(now: Date) -> Bool {
        let age = now.timeIntervalSince(time)
        return age > 15 * 60 || age < -5 * 60
    }
}

/// İstek gönderir; gövdeyi ve HTTP durum kodunu döndürür. Testlerde değiştirilir.
typealias Transport = @Sendable (URLRequest) async throws -> (Data, Int)

func defaultTransport() -> Transport {
    // Şifre ve sağlık verisi diske yazılmasın diye önbellek ve çerez diskte tutulmaz.
    let session = URLSession(configuration: .ephemeral)
    return { request in
        let (data, response) = try await session.data(for: request)
        return (data, (response as? HTTPURLResponse)?.statusCode ?? 0)
    }
}

func perform<Reply>(_ request: URLRequest, _ send: (URLRequest) async throws -> Reply) async throws -> Reply {
    do {
        return try await send(request)
    } catch let error as URLError where error.code == .cancelled {
        throw CancellationError()
    } catch let error as CancellationError {
        throw error
    } catch {
        throw SourceError.offline
    }
}

/// Bir sonraki sorguya kadar beklenecek saniye. Sensör 5 dakikada bir ölçer; yeni ölçüm bekleniyorsa
/// dakikada bir bakılır. Art arda hatalarda aralık 5 dakikaya kadar açılır.
public func nextPoll(lastReading: Date?, now: Date, failures: Int) -> TimeInterval {
    if failures > 0 { return min(300, 30 * pow(2, Double(min(failures, 5) - 1))) }
    guard let lastReading else { return 60 }
    let untilNext = lastReading.addingTimeInterval(5 * 60 + 15).timeIntervalSince(now)
    return untilNext > 0 ? min(untilNext, 315) : 60
}
