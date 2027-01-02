package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import java.util.List;
import org.bakimgunlugu.LoopModel.App;
import org.bakimgunlugu.LoopModel.Choice;
import org.bakimgunlugu.LoopModel.Device;
import org.bakimgunlugu.LoopModel.Devices;
import org.bakimgunlugu.LoopModel.Link;

/**
 * Loop ve Trio'yu kişinin kendi hesaplarıyla, tarayıcıdan kurma adımları. Projelerin belgeleri 28 Aralık 2026'da okundu; adımlar sık değiştiği için
 * her birinde resmî sayfanın bağlantısı vardır ve ayrıntı kopyalanmaz. Tedavi ayarı değeri yazılmaz.
 */
final class LoopGuide {
    private LoopGuide() {}

    /** Kapalı bir adım, sırası gelmeden de okunabilir. */
    record Text(String code, String title, List<String> lines, List<Link> links) {}

    static final List<String> CODES = List.of("team", "devices", "apple", "github", "secrets", "fork", "validate", "identifiers", "appstore", "testflight", "build", "install",
            "settings", "nightscout");
    /** Bunlardan biri eksikse derleme yeşil bitemez. */
    static final List<String> BEFORE_BUILD = List.of("apple", "github", "secrets", "fork", "validate", "identifiers", "appstore");

    private static final String LOOP = "https://loopkit.github.io/loopdocs/";
    private static final String TRIO = "https://triodocs.org/";
    private static final String TRIO_STEPS = "https://github.com/nightscout/Trio/blob/main/fastlane/testflight.md";

    static List<String> warnings() {
        return List.of(
                tr("Loop ve Trio onaylı tıbbi cihaz değildir. Gönüllülerin geliştirdiği açık kaynaklı projelerdir ve insülin verişini kendiliğinden değiştirir."),
                tr("Uygulamayı siz derler, siz kurar ve kendi sorumluluğunuzda kullanırsınız. Pompa ve sensör üreticileri bu kullanımı desteklemez."),
                tr("Başlamadan önce diyabet ekibinizle konuşun. Sistem durursa kullanacağınız yazılı bir yedek planınız, kaleminiz ve parmak ucu ölçüm cihazınız olsun."),
                tr("Bu uygulamanın iki projeyle de bağı yoktur. Kurulumu sizin adınıza yapmaz, tedavi ayarı önermez ve pompaya komut göndermez."),
                tr("Apple ve GitHub şifrenizi, anahtarlarınızı ve jetonlarınızı buraya yazmayın. Uygulama bunları istemez."));
    }

    static List<Choice> apps() {
        return List.of(
                new Choice(App.loop, "Loop", tr("iPhone 11 veya yenisi ya da iPhone SE (2. nesil ve sonrası), iOS 18 veya üstü.")),
                new Choice(App.trio, "Trio", tr("iPhone XS, XR veya yenisi ya da iPhone SE (2. nesil ve sonrası), iOS 17.6 veya üstü.")));
    }

    static List<Devices> devices() {
        String yes = tr("Evet"), no = tr("Hayır"), some = tr("Bazı modeller"), trial = tr("Deneme sürümünde");
        var notFound = tr("Türkiye'de satıldığını gösteren bir kaynak bulunamadı.");
        return List.of(
                new Devices(tr("Pompalar"), List.of(
                        new Device("Omnipod DASH", yes, yes, tr("Türkiye'de Medsalus satıyor. iPhone 16 ve 17e'de bazı podlarla bağlantı sorunu bildiriliyor.")),
                        new Device("Medtrum Nano", yes, yes, tr("Üreticinin Türkiye sitesi var; satışını ve fiyatını üreticiye sorun.")),
                        new Device(tr("Eski Medtronic (515–754)"), some, some, tr("Ara cihaz (RileyLink) gerekir. 523/723'te yazılım 2.4, 554/754'te 2.6A veya daha eski olmalı; yazılım geri alınamaz.")),
                        new Device("Dana-i, DanaRS-v3", yes, yes, notFound),
                        new Device("Omnipod 5", yes, yes, notFound),
                        new Device("Tandem Mobi", trial, trial, notFound),
                        new Device("Medtronic 770G, 780G", no, no, tr("Bu iki sistemle kullanılamaz.")))),
                new Devices(tr("Sensörler"), List.of(
                        new Device("Dexcom G7, ONE+", yes, yes, tr("Türkiye'de Medsalus satıyor.")),
                        new Device("Dexcom G6, ONE", yes, yes, tr("Medsalus, G6 vericisinin satışını bitirdiğini yazıyor.")),
                        new Device("FreeStyle Libre 2, 2 Plus", some, some, tr("Sensörün modeline ve satıldığı ülkeye bağlıdır; almadan önce resmî listeye bakın.")),
                        new Device("FreeStyle Libre 3, 3 Plus", trial, yes, tr("Trio'ya bağlıyken Libre uygulaması çalışmaz.")),
                        new Device("Accu-Chek SmartGuide", no, yes, tr("Trio'da iki kez parmak ucuyla ayarlanır.")),
                        new Device("Eversense E3, 365", yes, yes, notFound),
                        new Device("Medtronic Guardian", no, no, tr("İki uygulama da bu sensörü doğrudan okumaz.")))));
    }

    static String note() {
        return tr("Adımlar ve cihaz listesi projelerin belgelerinden 28 Aralık 2026'da alındı. Bağlantıdaki belge farklı yazıyorsa belgeye uyun.");
    }

    static List<Text> steps(App app) {
        var loop = app == App.loop;
        var name = app.title;
        return List.of(
                step("team", tr("Diyabet ekibinizle konuşun"), List.of(
                        tr("{0} kullanmak istediğinizi söyleyin ve hangi ayarları birlikte belirleyeceğinizi konuşun.", name),
                        tr("Sistem durursa, pompa bozulursa veya telefon kaybolursa ne yapacağınızı yazılı alın.")),
                        link(tr("Proje hakkında"), loop ? LOOP : TRIO)),
                step("devices", tr("Pompa, sensör ve telefonu kontrol edin"), List.of(
                        tr("Pompanız ve sensörünüz listede olmalı. Listede olmayan pompa çalışmaz; satın almadan önce resmî listeye bakın."),
                        tr("Telefonun kendiliğinden iOS güncellemesini kapatın. Yeni iOS sürümü, {0} yeniden derlenene kadar sorun çıkarabilir.", name)),
                        link(tr("Pompalar"), loop ? LOOP + "intro/pump/" : TRIO + "install/build/requirements/devices/pump/"),
                        link(tr("Sensörler"), loop ? LOOP + "intro/cgm/" : TRIO + "install/build/requirements/devices/cgm/"),
                        link(tr("Telefonlar"), loop ? LOOP + "intro/phone/" : TRIO + "install/build/mac/iphone/")),
                step("apple", tr("Apple geliştirici üyeliği alın"), List.of(
                        tr("Üyelik yılda 99 dolardır ve onaylanması birkaç gün sürebilir. Üyelik biterse uygulama yenilenemez."),
                        tr("Apple yılda birkaç kez sözleşmesini yeniler; onaylamazsanız derleme başarısız olur.")),
                        link(tr("Değerleri toplama"), loop ? LOOP + "browser/secrets/" : TRIO_STEPS)),
                step("github", tr("GitHub hesabı açın"), List.of(
                        tr("Ücretsiz hesap yeterlidir. Hesabın adını aşağıya yazarsanız sonraki adımların sonucu buradan denetlenir.")),
                        link("GitHub", "https://github.com/signup")),
                step("secrets", tr("Altı değeri toplayın"), List.of(
                        tr("TEAMID, FASTLANE_ISSUER_ID, FASTLANE_KEY_ID ve FASTLANE_KEY Apple'dan, GH_PAT GitHub'dan alınır. MATCH_PASSWORD'ü kendiniz belirlersiniz."),
                        tr("Hepsini kendi parola yöneticinizde saklayın. Bu uygulamaya, mesajlara veya ekran görüntüsüne koymayın."),
                        tr("GH_PAT için \"workflow\" yetkisini ve \"No expiration\" seçeneğini işaretleyin.")),
                        link(tr("Değerleri toplama"), loop ? LOOP + "browser/secrets/" : TRIO_STEPS)),
                step("fork", tr("Projeyi kendi hesabınıza kopyalayın"), List.of(
                        tr("{0} projesini \"Fork\" ile kopyalayın. Kopyanın adını değiştirmeyin.", app.official),
                        tr("Altı değeri GitHub'da Settings, Secrets and variables, Actions bölümüne birebir aynı adlarla girin."),
                        tr("Aynı yerde Variables sekmesine ENABLE_NUKE_CERTS adıyla true yazın; sertifika bununla kendiliğinden yenilenir.")),
                        link(tr("Kopyayı hazırlama"), loop ? LOOP + "browser/prepare-fork/" : TRIO_STEPS),
                        link(app.official, "https://github.com/" + app.official)),
                step("validate", tr("Değerleri doğrulayın"), List.of(
                        tr("Kopyanızda Actions sekmesini açın, \"1. Validate Secrets\" iş akışını çalıştırın. Bir iki dakikada yeşil olur.")),
                        link(tr("Kimlikleri hazırlama"), loop ? LOOP + "browser/identifiers/" : TRIO_STEPS)),
                step("identifiers", tr("Kimlikleri oluşturun"), List.of(
                        tr("Yine Actions sekmesinde \"2. Add Identifiers\" iş akışını çalıştırın ve yeşil olmasını bekleyin.")),
                        link(tr("Kimlikleri hazırlama"), loop ? LOOP + "browser/identifiers/" : TRIO_STEPS)),
                step("appstore", tr("Apple tarafını hazırlayın"), List.of(
                        tr("App Group oluşturup belgede yazan kimliklerin hepsine ekleyin."),
                        tr("{0} kimliğinde Time Sensitive Notifications özelliğini açın; kapalıysa derleme başarısız olur.", name),
                        tr("App Store Connect'te uygulama kaydını oluşturun. Uygulama mağazada yayımlanmaz.")),
                        link(tr("Uygulamayı hazırlama"), loop ? LOOP + "browser/prepare-app/" : TRIO_STEPS)),
                step("testflight", tr("TestFlight grubuna kendinizi ekleyin"), List.of(
                        tr("İç test grubu açın ve kullanacak yetişkinin Apple hesabını ekleyin."),
                        tr("Küçük çocuk TestFlight'ı kendi hesabıyla kullanamaz. Çocuğun telefonuna nasıl kurulacağı bir sonraki kurma adımının belgesinde yazar.")),
                        link(tr("TestFlight grubu"), loop ? LOOP + "browser/tf-users/" : TRIO_STEPS)),
                step("build", tr("{0} uygulamasını derleyin", name), List.of(
                        tr("Actions sekmesinde \"4. Build {0}\" iş akışını çalıştırın. Yaklaşık yarım saat sürer; bitmeden yenisini başlatmayın.", name),
                        tr("GitHub'da boş Mac yoksa derleme yaklaşık 15 dakika sonra düşer. Hafta sonu veya hafta içi 04.00–12.00 arasında yeniden deneyin.")),
                        link(tr("Derleme"), loop ? LOOP + "browser/build-yml/" : TRIO + "install/build/browser/actions/build-app/"),
                        link(tr("Hatalar"), LOOP + "browser/bb-errors/")),
                step("install", tr("Telefona kurun"), List.of(
                        tr("Yeşil işaretten yarım saat bir saat sonra Apple'dan e-posta gelir. TestFlight uygulamasından kurun."),
                        tr("TestFlight'ta otomatik güncellemeyi kapatın; yeni sürüme ne zaman geçeceğinizi siz seçin.")),
                        link(tr("Telefona kurma"), loop ? LOOP + "browser/phone-install/" : TRIO + "install/build/browser/install-from-testflight/")),
                step("settings", tr("Ayarları ekibinizle girin"), List.of(
                        tr("Bazal, oran, duyarlılık, hedef ve güvenlik sınırlarını diyabet ekibinizle belirleyin. Bu uygulama değer önermez."),
                        tr("Pompayı bağlamadan önce projenin güvenlik ve ayar sayfalarını baştan sona okuyun.")),
                        loop ? link(tr("Güvenlik soruları"), LOOP + "faqs/safety-faqs/") : link(tr("Ayarlar"), TRIO + "configuration/")),
                step("nightscout", tr("Nightscout ve bu günlüğe bağlayın"), List.of(
                        loop ? tr("Loop'ta Settings, Services, Nightscout yolunu izleyip sitenizin adresini ve API_SECRET değerini girin.")
                                : tr("Trio'da Settings, Services, Nightscout, Connect yolunu izleyip sitenizin adresini ve API Secret değerini girin. Ardından yüklemeyi açın."),
                        tr("Adres https:// ile başlasın, sonunda eğik çizgi olmasın."),
                        tr("Sonra bu uygulamanın telefondaki Cihazlarım ekranında Nightscout'u seçin. Uygulama yalnız okur; mümkünse okuma yetkili bir jeton kullanın.")),
                        link("Nightscout", loop ? LOOP + "setup/services/" : TRIO + "configuration/settings/services/nightscout/")));
    }

    private static Text step(String code, String title, List<String> lines, Link... links) {
        return new Text(code, title, lines, List.of(links));
    }

    private static Link link(String name, String url) {
        return new Link(name, url);
    }
}
