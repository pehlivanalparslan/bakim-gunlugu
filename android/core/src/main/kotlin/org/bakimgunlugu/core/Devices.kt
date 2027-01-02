package org.bakimgunlugu.core

// Piyasadaki sensör, pompa ve otomatik insülin uygulamaları ile verilerinin bu uygulamaya nasıl geldiği. Ekranlar cihazı buradan
// seçtirir; ikinci bir liste tutulmaz. iOS'taki karşılığı: Devices.swift; HEALTH orada
// Apple Sağlık'tır ve Loop ile Trio'nun yazdığı insülini de verir.

enum class DeviceKind(private val titleKey: String) {
    SENSOR(trKey("Sensör")), PUMP(trKey("Pompa")), APP(trKey("Otomatik insülin uygulaması")), PEN(trKey("Kalem"));

    val title get() = trOf(titleKey)
}

/** Verinin geldiği yol. */
enum class DataRoute(
    /** Uygulamadan bağlanılıyorsa kaynağı; dosya ve elle girişte yoktur. */
    val vendor: Vendor?,
    private val titleKey: String,
    /** Ne gelir, ne kadar geç gelir. */
    private val arrivesKey: String,
    /** Sırayla yapılacaklar. */
    private val stepKeys: List<String>,
    /** Dozlar kendiliğinden gelir; yanlışsa elle yazılmaları gerekir. */
    val bringsDoses: Boolean = false,
) {
    DEXCOM(
        Vendor.DEXCOM, trKey("Dexcom hesabı"), trKey("Şeker gelir, birkaç dakika içinde."),
        listOf(trKey("Dexcom uygulamasında Paylaşım'ı açın ve en az bir takipçi ekleyin."), trKey("Burada sensörü takan kişinin Dexcom hesabıyla girin.")),
    ),
    LIBRE(
        Vendor.LIBRE, trKey("LibreLinkUp hesabı"), trKey("Şeker gelir, birkaç dakika içinde."),
        listOf(trKey("Libre uygulamasından LibreLinkUp daveti gönderin."), trKey("LibreLinkUp uygulamasında daveti kabul edin."), trKey("Burada LibreLinkUp hesabıyla girin.")),
    ),
    EVERSENSE(
        Vendor.EVERSENSE, trKey("Eversense NOW hesabı"), trKey("Şeker gelir, birkaç dakika içinde."),
        listOf(trKey("Eversense uygulamasından takip daveti gönderin ve Eversense NOW'da kabul edin."), trKey("Burada Eversense NOW hesabıyla girin.")),
    ),
    MEDTRUM(
        Vendor.MEDTRUM, trKey("EasyFollow hesabı"), trKey("Şeker gelir, birkaç dakika içinde. İnsülin gelmez."),
        listOf(trKey("Medtrum uygulamasından EasyFollow hesabına takip izni verin."), trKey("Burada EasyFollow hesabıyla girin.")),
    ),
    TWIIST(
        Vendor.TWIIST, trKey("twiist insiight hesabı"), trKey("Şeker gelir, birkaç dakika içinde. İnsülin gelmez."),
        listOf(trKey("twiist uygulamasından veriyi bir takip hesabıyla paylaşın."), trKey("Burada twiist insiight hesabıyla girin.")),
    ),
    TANDEM(
        Vendor.TANDEM, trKey("Tandem Source hesabı"), trKey("Şeker, boluslar ve bazal gelir, yaklaşık bir saat geç. Son dozlar bilinmediği için doz hesabı yapılmaz."),
        listOf(trKey("Tandem'in telefon uygulamasının veri yüklediğini kontrol edin."), trKey("Burada Tandem Source hesabıyla girin.")),
        bringsDoses = true,
    ),
    GLOOKO(
        Vendor.GLOOKO, trKey("Glooko hesabı"),
        trKey("Boluslar ve bazal gelir. Omnipod 5'te en az 30 dakika geç, diğer cihazlarda Glooko'ya yüklendikçe. Son dozlar bilinmediği için doz hesabı yapılmaz."),
        listOf(trKey("Cihazı kendi uygulamasından veya Glooko uygulamasından Glooko hesabına bağlayın."), trKey("my.glooko.com sitesinde kayıtların göründüğünü kontrol edin."), trKey("Burada aynı e-posta ve şifreyle girin.")),
        bringsDoses = true,
    ),
    NIGHTSCOUT(
        Vendor.NIGHTSCOUT, trKey("Nightscout sitesi"), trKey("Nightscout, şeker ve insülin verisini size ait bir sitede toplayan ayrı bir yazılımdır. Böyle bir siteniz yoksa bu yolu kullanmayın. Varsa siteye ne yazılıyorsa o gelir, birkaç dakika içinde."),
        listOf(trKey("Cihazı okuyan uygulamada (Loop, Trio, AndroidAPS, xDrip+ gibi) Nightscout'a yüklemeyi açın."), trKey("Burada sitenizin adresini ve okuma anahtarını girin.")),
        bringsDoses = true,
    ),
    HEALTH(
        Vendor.HEALTH, trKey("Health Connect (Android)"), trKey("Şeker gelir; ne kadar geç geldiği kaydı yazan uygulamaya bağlıdır. İnsülin gelmez."),
        listOf(trKey("Uygulamanın ayarlarında Health Connect'e yazmayı açın."), trKey("Burada Health Connect'i seçip okuma izni verin."), trKey("Kayıtları yazan uygulamayı seçin.")),
    ),
    FILE(
        null, trKey("Dosyadan aktarma"), trKey("Geçmiş kayıtlar gelir; canlı değildir."),
        listOf(trKey("Üreticinin sitesinden (Clarity, LibreView veya CareLink) kayıtlarınızı CSV dosyası olarak indirin."), trKey("Günlüğün web sayfasında \"Dosyadan aktar\" bölümüne yükleyin.")),
    ),
    MANUAL(
        null, trKey("Elle giriş"), trKey("Kendiliğinden veri gelmez."),
        listOf(trKey("Kayıtları \"+\" düğmesiyle yazın.")),
    );

    val title get() = trOf(titleKey)
    val arrives get() = trOf(arrivesKey)
    val steps get() = stepKeys.map(::trOf)
    val untried get() = vendor?.untried == true
}

/** routes en uygun olandan başlar; adlar çevrilmez. */
enum class KnownDevice(val id: String, val title: String, val kind: DeviceKind, val routes: List<DataRoute>, private val noteKey: String? = null) {
    DEXCOM("dexcom", "Dexcom G6, G7", DeviceKind.SENSOR, listOf(DataRoute.DEXCOM, DataRoute.NIGHTSCOUT, DataRoute.FILE)),
    LIBRE("libre", "FreeStyle Libre 2, 3", DeviceKind.SENSOR, listOf(DataRoute.LIBRE, DataRoute.NIGHTSCOUT, DataRoute.FILE)),
    MEDTRUM_SENSOR("medtrum-sensor", "Medtrum TouchCare Nano CGM", DeviceKind.SENSOR, listOf(DataRoute.MEDTRUM, DataRoute.NIGHTSCOUT)),
    MEDTRONIC_SENSOR("medtronic-sensor", "Medtronic Guardian, Simplera", DeviceKind.SENSOR, listOf(DataRoute.NIGHTSCOUT, DataRoute.FILE),
        trKey("CareLink'e doğrudan bağlanılmaz. Canlı veri için Android telefonda xDrip+ CareLink'i izleyip Nightscout'a yükleyebilir; geçmiş için CareLink dosyasını aktarın.")),
    EVERSENSE("eversense", "Eversense", DeviceKind.SENSOR, listOf(DataRoute.EVERSENSE, DataRoute.NIGHTSCOUT)),
    SIBIONICS("sibionics", "Sibionics GS1, GS3", DeviceKind.SENSOR, listOf(DataRoute.HEALTH, DataRoute.NIGHTSCOUT, DataRoute.MANUAL),
        trKey("Sibionics hesabı başka uygulamalara açık değil, doğrudan bağlanılamaz. Android'de Juggluco uygulaması sensörü kendisi okuyup Health Connect'e yazabilir; uzaktan izlemek için Nightscout'a yükler. Sibionics uygulamasında sensör bağlantısını kapatın, çünkü ikisi aynı sensörü birlikte okuyamaz. O uygulama artık uyarmaz: düşük şeker alarmını Juggluco'da kurun. İlk günlerde değeri parmak ölçümüyle karşılaştırın.")),
    OTHER_SENSOR("other-sensor", trKey("Başka bir sensör"), DeviceKind.SENSOR, listOf(DataRoute.NIGHTSCOUT, DataRoute.HEALTH, DataRoute.MANUAL)),

    OMNIPOD_5("omnipod-5", "Omnipod 5", DeviceKind.PUMP, listOf(DataRoute.GLOOKO, DataRoute.MANUAL)),
    OMNIPOD_DASH("omnipod-dash", "Omnipod DASH", DeviceKind.PUMP, listOf(DataRoute.NIGHTSCOUT, DataRoute.GLOOKO, DataRoute.MANUAL),
        trKey("Pod'u Loop, Trio veya AndroidAPS yönetiyorsa Nightscout, kendi kumandasıyla kullanılıyorsa Glooko seçin.")),
    MEDTRONIC("medtronic", "Medtronic 780G, 640G, Veo, Paradigm", DeviceKind.PUMP, listOf(DataRoute.NIGHTSCOUT, DataRoute.FILE, DataRoute.MANUAL),
        trKey("CareLink'e doğrudan bağlanılmaz. Canlı veri için Android telefonda xDrip+ CareLink'i izleyip Nightscout'a yükleyebilir; geçmiş için CareLink dosyasını aktarın.")),
    MEDTRUM("medtrum", "Medtrum Nano", DeviceKind.PUMP, listOf(DataRoute.NIGHTSCOUT, DataRoute.MANUAL)),
    TANDEM("tandem", "Tandem t:slim X2, Mobi", DeviceKind.PUMP, listOf(DataRoute.TANDEM, DataRoute.NIGHTSCOUT, DataRoute.GLOOKO, DataRoute.MANUAL)),
    DANA("dana", "Dana RS, Dana-i", DeviceKind.PUMP, listOf(DataRoute.NIGHTSCOUT, DataRoute.GLOOKO, DataRoute.MANUAL)),
    YPSOPUMP("ypsopump", "mylife YpsoPump", DeviceKind.PUMP, listOf(DataRoute.GLOOKO, DataRoute.NIGHTSCOUT, DataRoute.MANUAL),
        trKey("mylife bulutuna doğrudan bağlanılmaz: kayıtlar üreticinin uygulamasındaki bir anahtarla kilitli.")),
    TWIIST("twiist", "twiist", DeviceKind.PUMP, listOf(DataRoute.NIGHTSCOUT, DataRoute.MANUAL)),
    OTHER_PUMP("other-pump", trKey("Başka bir pompa"), DeviceKind.PUMP, listOf(DataRoute.NIGHTSCOUT, DataRoute.GLOOKO, DataRoute.MANUAL)),

    LOOP("loop", "Loop", DeviceKind.APP, listOf(DataRoute.NIGHTSCOUT)),
    TRIO("trio", "Trio, iAPS", DeviceKind.APP, listOf(DataRoute.NIGHTSCOUT)),
    ANDROID_APS("androidaps", "AndroidAPS", DeviceKind.APP, listOf(DataRoute.NIGHTSCOUT)),
    CAMAPS("camaps", "CamAPS FX", DeviceKind.APP, listOf(DataRoute.GLOOKO, DataRoute.MANUAL)),

    PEN("pen", trKey("İnsülin kalemi"), DeviceKind.PEN, listOf(DataRoute.MANUAL, DataRoute.GLOOKO),
        trKey("Glooko'dan yalnız hızlı etkili insülin okunur; uzun etkili dozu elle yazın."));

    /** Marka adları çeviri dosyasında yoktur ve olduğu gibi kalır. */
    val label get() = if (this == OTHER_SENSOR || this == OTHER_PUMP || this == PEN) trOf(title) else title
    val note get() = noteKey?.let(::trOf)
}
