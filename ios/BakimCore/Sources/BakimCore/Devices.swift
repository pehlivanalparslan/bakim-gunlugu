// Piyasadaki sensör, pompa ve otomatik insülin uygulamaları ile verilerinin bu uygulamaya nasıl geldiği. Ekranlar cihazı buradan
// seçtirir; ikinci bir liste tutulmaz. Android'deki karşılığı: Devices.kt; .health orada Health Connect'tir.

public enum DeviceKind: String, CaseIterable, Sendable {
    case sensor, pump, app, pen

    public var title: String {
        switch self {
        case .sensor: tr("Sensör")
        case .pump: tr("Pompa")
        case .app: tr("Otomatik insülin uygulaması")
        case .pen: tr("Kalem")
        }
    }
}

/// Verinin geldiği yol.
public enum DataRoute: String, CaseIterable, Sendable {
    case dexcom, libre, eversense, medtrum, twiist, tandem, glooko, nightscout, file, manual, health

    /// Uygulamadan bağlanılıyorsa kaynağı; dosya ve elle girişte yoktur.
    public var vendor: Vendor? { Vendor(rawValue: rawValue) }

    public var title: String {
        switch self {
        case .dexcom: tr("Dexcom hesabı")
        case .libre: tr("LibreLinkUp hesabı")
        case .eversense: tr("Eversense NOW hesabı")
        case .medtrum: tr("EasyFollow hesabı")
        case .twiist: tr("twiist insiight hesabı")
        case .tandem: tr("Tandem Source hesabı")
        case .glooko: tr("Glooko hesabı")
        case .nightscout: tr("Nightscout sitesi")
        case .file: tr("Dosyadan aktarma")
        case .manual: tr("Elle giriş")
        case .health: tr("Apple Sağlık (iPhone)")
        }
    }

    /// Ne gelir, ne kadar geç gelir.
    public var arrives: String {
        switch self {
        case .dexcom: tr("Şeker gelir, birkaç dakika içinde.")
        case .libre: tr("Şeker gelir, birkaç dakika içinde.")
        case .eversense: tr("Şeker gelir, birkaç dakika içinde.")
        case .medtrum: tr("Şeker gelir, birkaç dakika içinde. İnsülin gelmez.")
        case .twiist: tr("Şeker gelir, birkaç dakika içinde. İnsülin gelmez.")
        case .tandem: tr("Şeker, boluslar ve bazal gelir, yaklaşık bir saat geç. Son dozlar bilinmediği için doz hesabı yapılmaz.")
        case .glooko: tr("Boluslar ve bazal gelir. Omnipod 5'te en az 30 dakika geç, diğer cihazlarda Glooko'ya yüklendikçe. Son dozlar bilinmediği için doz hesabı yapılmaz.")
        case .nightscout: tr("Nightscout, şeker ve insülin verisini size ait bir sitede toplayan ayrı bir yazılımdır. Böyle bir siteniz yoksa bu yolu kullanmayın. Varsa siteye ne yazılıyorsa o gelir, birkaç dakika içinde.")
        case .file: tr("Geçmiş kayıtlar gelir; canlı değildir.")
        case .manual: tr("Kendiliğinden veri gelmez.")
        case .health: tr("Şeker, boluslar ve bazal gelir, birkaç dakika geç; telefon kilitliyken gelmez. Son dozlar geç yazıldığı için doz hesabı çoğu zaman yapılmaz.")
        }
    }

    /// Sırayla yapılacaklar.
    public var steps: [String] {
        switch self {
        case .dexcom: [tr("Dexcom uygulamasında Paylaşım'ı açın ve en az bir takipçi ekleyin."), tr("Burada sensörü takan kişinin Dexcom hesabıyla girin.")]
        case .libre: [tr("Libre uygulamasından LibreLinkUp daveti gönderin."), tr("LibreLinkUp uygulamasında daveti kabul edin."), tr("Burada LibreLinkUp hesabıyla girin.")]
        case .eversense: [tr("Eversense uygulamasından takip daveti gönderin ve Eversense NOW'da kabul edin."), tr("Burada Eversense NOW hesabıyla girin.")]
        case .medtrum: [tr("Medtrum uygulamasından EasyFollow hesabına takip izni verin."), tr("Burada EasyFollow hesabıyla girin.")]
        case .twiist: [tr("twiist uygulamasından veriyi bir takip hesabıyla paylaşın."), tr("Burada twiist insiight hesabıyla girin.")]
        case .tandem: [tr("Tandem'in telefon uygulamasının veri yüklediğini kontrol edin."), tr("Burada Tandem Source hesabıyla girin.")]
        case .glooko: [tr("Cihazı kendi uygulamasından veya Glooko uygulamasından Glooko hesabına bağlayın."), tr("my.glooko.com sitesinde kayıtların göründüğünü kontrol edin."), tr("Burada aynı e-posta ve şifreyle girin.")]
        case .nightscout: [tr("Cihazı okuyan uygulamada (Loop, Trio, AndroidAPS, xDrip+ gibi) Nightscout'a yüklemeyi açın."), tr("Burada sitenizin adresini ve okuma anahtarını girin.")]
        case .file: [tr("Üreticinin sitesinden (Clarity, LibreView veya CareLink) kayıtlarınızı CSV dosyası olarak indirin."), tr("Günlüğün web sayfasında \"Dosyadan aktar\" bölümüne yükleyin.")]
        case .manual: [tr("Kayıtları \"+\" düğmesiyle yazın.")]
        case .health: [tr("Uygulamanın ayarlarında Apple Sağlık'a yazmayı açın."), tr("Burada Apple Sağlık'ı seçip okuma izni verin."), tr("Kayıtları yazan uygulamayı seçin.")]
        }
    }

    /// Dozlar kendiliğinden gelir; yanlışsa elle yazılmaları gerekir.
    public var bringsDoses: Bool { vendor?.givesInsulin == true }
    public var untried: Bool { vendor?.untried == true }
}

/// `routes` en uygun olandan başlar; marka adları çevrilmez.
public struct KnownDevice: Identifiable, Equatable, Sendable {
    public let id: String
    public let title: String
    public let kind: DeviceKind
    public let routes: [DataRoute]
    public var note: String?

    /// Metinler seçili dilde kurulur; dil değişince yeniden okunmalıdır.
    public static var all: [KnownDevice] {
        [
            KnownDevice(id: "dexcom", title: "Dexcom G6, G7", kind: .sensor, routes: [.dexcom, .nightscout, .file]),
            KnownDevice(id: "libre", title: "FreeStyle Libre 2, 3", kind: .sensor, routes: [.libre, .nightscout, .file]),
            KnownDevice(id: "medtrum-sensor", title: "Medtrum TouchCare Nano CGM", kind: .sensor, routes: [.medtrum, .nightscout]),
            KnownDevice(id: "medtronic-sensor", title: "Medtronic Guardian, Simplera", kind: .sensor, routes: [.nightscout, .file],
                        note: tr("CareLink'e doğrudan bağlanılmaz. Canlı veri için Android telefonda xDrip+ CareLink'i izleyip Nightscout'a yükleyebilir; geçmiş için CareLink dosyasını aktarın.")),
            KnownDevice(id: "eversense", title: "Eversense", kind: .sensor, routes: [.eversense, .nightscout]),
            KnownDevice(id: "sibionics", title: "Sibionics GS1, GS3", kind: .sensor, routes: [.nightscout, .health, .manual],
                        note: tr("Sibionics hesabı başka uygulamalara açık değil, doğrudan bağlanılamaz. Bir Android telefonda Juggluco uygulaması sensörü kendisi okuyup Nightscout'a yükleyebilir. Sibionics uygulamasında sensör bağlantısını kapatın, çünkü ikisi aynı sensörü birlikte okuyamaz. O uygulama artık uyarmaz: düşük şeker alarmını Juggluco'da kurun. İlk günlerde değeri parmak ölçümüyle karşılaştırın. GS1 Eco uygulaması Apple Sağlık'a bağlanır, ama şekeri oraya yazdığı doğrulanmadı.")),
            KnownDevice(id: "other-sensor", title: tr("Başka bir sensör"), kind: .sensor, routes: [.nightscout, .health, .manual]),
            KnownDevice(id: "omnipod-5", title: "Omnipod 5", kind: .pump, routes: [.glooko, .manual]),
            KnownDevice(id: "omnipod-dash", title: "Omnipod DASH", kind: .pump, routes: [.nightscout, .glooko, .manual],
                        note: tr("Pod'u Loop, Trio veya AndroidAPS yönetiyorsa Nightscout, kendi kumandasıyla kullanılıyorsa Glooko seçin.")),
            KnownDevice(id: "medtronic", title: "Medtronic 780G, 640G, Veo, Paradigm", kind: .pump, routes: [.nightscout, .file, .manual],
                        note: tr("CareLink'e doğrudan bağlanılmaz. Canlı veri için Android telefonda xDrip+ CareLink'i izleyip Nightscout'a yükleyebilir; geçmiş için CareLink dosyasını aktarın.")),
            KnownDevice(id: "medtrum", title: "Medtrum Nano", kind: .pump, routes: [.nightscout, .manual]),
            KnownDevice(id: "tandem", title: "Tandem t:slim X2, Mobi", kind: .pump, routes: [.tandem, .nightscout, .glooko, .manual]),
            KnownDevice(id: "dana", title: "Dana RS, Dana-i", kind: .pump, routes: [.nightscout, .glooko, .manual]),
            KnownDevice(id: "ypsopump", title: "mylife YpsoPump", kind: .pump, routes: [.glooko, .nightscout, .manual],
                        note: tr("mylife bulutuna doğrudan bağlanılmaz: kayıtlar üreticinin uygulamasındaki bir anahtarla kilitli.")),
            KnownDevice(id: "twiist", title: "twiist", kind: .pump, routes: [.nightscout, .manual]),
            KnownDevice(id: "other-pump", title: tr("Başka bir pompa"), kind: .pump, routes: [.nightscout, .glooko, .manual]),
            KnownDevice(id: "loop", title: "Loop", kind: .app, routes: [.nightscout, .health]),
            KnownDevice(id: "trio", title: "Trio, iAPS", kind: .app, routes: [.nightscout, .health]),
            KnownDevice(id: "androidaps", title: "AndroidAPS", kind: .app, routes: [.nightscout]),
            KnownDevice(id: "camaps", title: "CamAPS FX", kind: .app, routes: [.glooko, .manual]),
            KnownDevice(id: "pen", title: tr("İnsülin kalemi"), kind: .pen, routes: [.manual, .glooko],
                        note: tr("Glooko'dan yalnız hızlı etkili insülin okunur; uzun etkili dozu elle yazın.")),
        ]
    }
}
