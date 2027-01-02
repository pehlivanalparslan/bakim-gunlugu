package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;
import static org.bakimgunlugu.Texts.trKey;
import static org.bakimgunlugu.Texts.trOf;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.bakimgunlugu.CareModel.Source;
import org.bakimgunlugu.CareModel.TripGuide;
import org.bakimgunlugu.CareModel.TripPlan;

/**
 * Yolculuk kuralları ve kaynakları; kaynaklar 28 Aralık 2026'da okundu. Doz veya bazal saati yazılmaz: saat farkında yalnız neyin değiştiği ve
 * ekiple neyin kararlaştırılacağı söylenir. Kaynaklar arasında fark varsa temkinli olanı yazılır ve fark belirtilir.
 */
final class TripGuides {
    private TripGuides() {}

    private static final Source CDC = new Source(trKey("CDC, diyabetle seyahat (2024)"), "https://www.cdc.gov/diabetes/about/tips-for-traveling-with-diabetes.html");
    private static final Source DIABETES_UK = new Source(trKey("Diabetes UK, seyahat (2025)"), "https://www.diabetes.org.uk/living-with-diabetes/life-with-diabetes/travel");
    private static final Source BREAKTHROUGH = new Source(trKey("Breakthrough T1D İngiltere, seyahat (2026)"), "https://breakthrought1d.org.uk/knowledge-support/living-with-type-1-diabetes/everyday-life/travelling/");
    private static final Source EU = new Source(trKey("Avrupa Komisyonu, hava yolcuları"), "https://transport.ec.europa.eu/transport-modes/air/aviation-security/information-air-travellers_en");
    private static final Source MFA = new Source(trKey("T.C. Dışişleri Bakanlığı, havayolu yolcu taşımacılığı"), "https://www.mfa.gov.tr/havayolu-yolcu-tasimaciligi.tr.mfa");
    private static final Source DEXCOM = new Source(trKey("Dexcom, G7 ile havalimanı güvenliği"), "https://www.dexcom.com/en-us/faqs/can-i-wear-dexcom-g7-through-security-or-while-flying");
    private static final Source TDC = new Source(trKey("Türk Diyabet Cemiyeti, diyabet ve seyahat"), "https://www.diyabetcemiyeti.org/diyabet-hakkinda/diyabet-ve-seyahat.html");
    private static final Source CCJM = new Source(trKey("Cleveland Clinic Journal of Medicine (2018)"), "https://www.ccjm.org/content/85/7/537");
    private static final Source YELLOW_BOOK = new Source(trKey("CDC Yellow Book, kronik hastalıkla seyahat (2024)"), "https://wwwnc.cdc.gov/travel/yellowbook/2024/additional-considerations/travelers-with-chronic-illnesses");

    static List<TripGuide> of(TripPlan plan, TripClock clock) {
        var guides = new ArrayList<TripGuide>();
        if (Boolean.FALSE.equals(plan.flight())) guides.add(road());
        else guides.addAll(List.of(security(), onBoard()));
        guides.add(storage());
        if (clock.changes() || !clock.known()) guides.add(clock(clock, plan.country() != null));
        guides.add(there(plan.country() != null));
        return guides;
    }

    private static TripGuide security() {
        return guide(tr("Havalimanında"), List.of(
                tr("İnsülini ve bütün malzemeyi el bagajına koyun. Bagaja verilen insülin donabilir; donmuş insülin kullanılmaz."),
                tr("Pompayı ve sensörü X-ray cihazından ve tam vücut tarayıcısından geçirmeyin, elle arama isteyin; yedekler için de böyledir. Takılı cihazı çıkarmanız gerekmez."),
                tr("Üreticinin kuralı farklı olabilir: Dexcom, takılı G7 ile metal dedektörden ve vücut tarayıcısından geçilebileceğini, G7'nin bagaj taramasından zarar görmediğini yazıyor. Pompanız için kılavuzuna bakın."),
                tr("Kabinde sıvı sınırı kap başına 100 ml'dir. Avrupa Birliği'nde yolculukta gereken ilaç bu sınıra girmez, belge istenebilir."),
                tr("Türkiye'de Dışişleri'nin listesinde iğne yasak eşya sayılıyor, insülin için ayrı bir kural yazmıyor. Raporu elinizin altında tutun, kuralı havayoluna önceden sorun.")),
                CDC, DIABETES_UK, DEXCOM, EU, MFA);
    }

    private static TripGuide onBoard() {
        return guide(tr("Uçakta"), List.of(
                tr("Basınç değişimi pompanın verdiği insülini değiştirebilir. Kalkışta ve inişte şekere daha sık bakın."),
                tr("Hızlı şeker, ölçüm cihazı ve insülin elinizin altında dursun."),
                tr("Dexcom G7, telefon uçak modundayken de ölçer; uygulamayı açık bırakın. İnternet yokken sizi uzaktan izleyenler canlı şekeri göremez."),
                tr("Bir iki saatte bir kalkıp yürüyün.")),
                CDC, DIABETES_UK, DEXCOM);
    }

    private static TripGuide road() {
        return guide(tr("Yolda"), List.of(
                tr("İnsülini torpido gözüne, bagaja veya sırt çantasının dış cebine koymayın; park edilmiş sıcak arabada bırakmayın."),
                tr("Hızlı şeker, atıştırmalık ve bol su elinizin altında dursun."),
                tr("Yemek ve hareket düzeni değişir; şekere her zamankinden sık bakın.")),
                CDC, TDC);
    }

    private static TripGuide storage() {
        return guide(tr("İnsülini koruma"), List.of(
                tr("İnsülini 4–30 °C arasında tutun. Açılmış kalemin kaç gün dayandığı prospektüsünde yazar."),
                tr("Soğutucu çanta ve jel paketi kullanın; insülin buza veya donmuş pakete değmesin, buzluğa girmesin."),
                tr("Doğrudan güneşte ve sıcak arabada bırakmayın. Rengi veya görünüşü değişen, donmuş ya da ısınmış insülini kullanmayın.")),
                CDC, DIABETES_UK, CCJM);
    }

    private static TripGuide clock(TripClock clock, boolean abroad) {
        var lines = new ArrayList<String>();
        if (clock.known()) {
            lines.add(clock.atStart().equals(clock.atEnd()) ? tr("Orada saat {0}.", TripClock.text(clock.atStart()))
                    : tr("Gidiş günü orada saat {0}, dönüş günü {1}: bu arada orada saat değişiyor.", TripClock.text(clock.atStart()), TripClock.text(clock.atEnd())));
            if (clock.atStart() < 0) lines.add(tr("Batıya gidince o gün uzar, dönüşte kısalır. Günlük insülin gereksinimi ve öğün araları değişebilir."));
            if (clock.atStart() > 0) lines.add(tr("Doğuya gidince o gün kısalır, dönüşte uzar. Günlük insülin gereksinimi ve öğün araları değişebilir."));
        } else {
            lines.add(abroad ? tr("Bu ülkede birden çok saat dilimi var; farkı görmek için seyahati düzenleyip yeri seçin.") : tr("Saat farkını görmek için seyahati düzenleyip gideceğiniz ülkeyi seçin."));
        }
        lines.add(tr("Pompanın bazal programı pompanın saatine göre çalışır: saati değiştirince gece ve gündüz bazalı da kayar."));
        lines.add(tr("Ekibinize sorun: Pompanın saatini ne zaman, tek seferde mi adım adım mı değiştireyim? Uzun etkili insülini yolculuk günü hangi saatte yapayım? Yolda hangi sıklıkta ölçeyim?"));
        lines.add(tr("Uygulama saat farkı için doz veya bazal saati yazmaz. Günlük Türkiye saatiyle tutulur; kayıt eklerken saati Türkiye saatine göre yazın."));
        return guide(tr("Saat farkı"), lines, DIABETES_UK, YELLOW_BOOK, BREAKTHROUGH);
    }

    private static TripGuide there(boolean abroad) {
        var lines = new ArrayList<>(List.of(
                tr("Sıcakta insülin daha hızlı etki edebilir ve şeker düşebilir; soğukta yavaşlar, ısınınca hızlanır. Şekere daha sık bakın."),
                tr("Yürüyüş, yüzme ve kayak şekeri düşürebilir; hızlı şekeri yanınızda taşıyın."),
                tr("Yanınızdakilere düşük şekerde ne yapacaklarını ve glukagonun yerini söyleyin.")));
        if (abroad) {
            lines.add(tr("Bazı ülkelerde şeker mmol/L ile yazılır: 1 mmol/L yaklaşık 18 mg/dL'dir. Cihazınızın birimini değiştirmeyin."));
            lines.add(tr("İnsülinin adı ülkeden ülkeye değişebilir. Oradan alırken etken maddeyi ve mililitredeki üniteyi eczacıyla karşılaştırın."));
        }
        return guide(tr("Gittiğiniz yerde"), lines, DIABETES_UK, BREAKTHROUGH);
    }

    private static TripGuide guide(String title, List<String> lines, Source... sources) {
        return new TripGuide(title, lines, Stream.of(sources).map(s -> new Source(trOf(s.name()), s.url())).toList());
    }
}
