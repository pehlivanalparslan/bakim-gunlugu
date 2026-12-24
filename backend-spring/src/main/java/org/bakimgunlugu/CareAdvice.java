package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import org.bakimgunlugu.CareInput.ExerciseCheck;
import org.bakimgunlugu.CareModel.Advice;
import org.bakimgunlugu.CareModel.CardSection;

/**
 * Yayımlanmış rehberlerdeki eşiklerle yapılacaklar. İnsülin dozu hesaplanmaz.
 * Keton: ISPAD 2022 hastalık günü (https://ispad.org/asset/6551D05A-156C-4772-A32A6D663FCFC2D4) ve BSPED hastalık günü rehberi.
 * Egzersiz: ISPAD 2022 egzersiz, EASD/ISPAD 2025 otomatik insülin (https://doi.org/10.1007/s00125-024-06308-z), MEB Tip 1 diyabet yönergesi.
 * Düşük şeker: Sağlık Bakanlığı, Okulda Diyabet Bakımı ve Teknoloji Kullanımı.
 */
final class CareAdvice {
    private CareAdvice() {}

    private static final BigDecimal KETONE_RAISED = new BigDecimal("0.6");
    private static final BigDecimal KETONE_HIGH = new BigDecimal("1.5");
    private static final BigDecimal KETONE_EMERGENCY = new BigDecimal("3");
    private static final BigDecimal SUGAR_PER_KG = new BigDecimal("0.3");

    static final int LOW = 70;
    private static final int EXERCISE_MIN = 90;
    private static final int EXERCISE_COMFORT = 126;
    private static final int HIGH = 250;

    private static String emergencySigns() {
        return tr("Şu durumlarda beklemeden acile gidin veya 112'yi arayın: 2 saatten uzun süren kusma, sıvı içememe, hızlı ve derin soluma, şiddetli karın ağrısı, uyku hâli veya bilinç bulanıklığı, şekerin 70'in üzerinde tutulamaması.");
    }

    static boolean raised(BigDecimal ketone) {
        return ketone.compareTo(KETONE_RAISED) >= 0;
    }

    static Advice ketone(BigDecimal value, boolean vomiting) {
        if (value.compareTo(KETONE_EMERGENCY) >= 0 || vomiting && value.compareTo(KETONE_HIGH) >= 0) {
            return new Advice("emergency", tr("Acile gidin"), List.of(
                    vomiting ? tr("Yüksek keton ve kusma birlikte ketoasidoz belirtisidir. Beklemeyin; çocuk uykulu veya bilinci bulanıksa 112'yi arayın.")
                            : tr("Keton 3,0 mmol/L veya üstü ketoasidoz olasılığı demektir. Beklemeyin; uyku hâli veya bilinç bulanıklığı varsa 112'yi arayın."),
                    tr("Yanınıza keton ve şeker ölçümlerini, son insülin saatlerini ve pompayı alın."),
                    tr("Otomatik mod (kapalı döngü) açıksa kapatın.")));
        }
        if (value.compareTo(KETONE_HIGH) >= 0) {
            return new Advice("stop", tr("Keton yüksek"), List.of(
                    tr("Ek hızlı etkili insülin gerekir. Miktarı hastalık günü planınıza göre belirleyin ve kalemle verin."),
                    tr("Pompa kullanılıyorsa seti hemen değiştirin; tıkanmış set insülini iletmez. Otomatik modu kapatın."),
                    tr("Şekeri ve ketonu 1–2 saatte bir ölçün, gece de sürdürün. Ek insülin ve sıvıya rağmen keton 1,5 veya üstünde kalıyorsa acile gidin."),
                    tr("Az az ve sık sık sıvı verin. Egzersiz yapılmaz."),
                    emergencySigns()));
        }
        if (raised(value)) {
            return new Advice("caution", tr("Keton yükselmeye başlamış"), List.of(
                    tr("Şekere de bakın. Şeker yüksekse hastalık günü planınızdaki ek insülini kalemle verin; şeker düşükse önce karbonhidratlı sıvı verin."),
                    tr("Pompa kullanılıyorsa seti ve bağlantıyı kontrol edin; düzeltme dozundan sonra şeker düşmüyorsa seti değiştirin. Otomatik modu kapatın."),
                    tr("Şekeri ve ketonu 2 saat içinde yeniden ölçün, gece de sürdürün."),
                    emergencySigns()));
        }
        var steps = new ArrayList<>(List.of(
                tr("Hastalık sürüyorsa şekeri ve ketonu 2 saat sonra yeniden ölçün. Hastalıkta insülin tamamen kesilmez."),
                tr("Sık sık sıvı verin.")));
        if (vomiting) steps.add(emergencySigns());
        return new Advice(vomiting ? "caution" : "ok", tr("Keton normal"), steps);
    }

    static Advice exercise(ExerciseCheck c) {
        if (c.severeLow()) {
            return new Advice("stop", tr("Bugün egzersiz yok"),
                    List.of(tr("Son 24 saatte ağır düşük şeker (50 mg/dL veya altı, ya da başkasının yardımını gerektiren düşüklük) yaşandıysa egzersiz yapılmaz.")));
        }
        if (c.glucoseMgDl() < LOW) {
            return new Advice("stop", tr("Önce düşük şekeri düzeltin"), List.of(
                    tr("Kilo başına 0,3 gram hızlı şeker verin (30 kg için 9 g), 15 dakika sonra yeniden ölçün, hâlâ düşükse yineleyin."),
                    tr("Şeker 90 mg/dL'nin üstüne çıkıp yükselmeye başlayınca bu kontrolü yeniden yapın.")));
        }
        var ketone = c.ketoneMmolL();
        if (ketone != null && ketone.compareTo(KETONE_HIGH) >= 0) {
            return new Advice("stop", tr("Egzersiz yapılmaz"), List.of(tr("Keton 1,5 mmol/L veya üstü. Ketonu kaydedip hastalık günü adımlarını izleyin.")));
        }
        if (ketone != null && raised(ketone)) {
            return new Advice("stop", tr("Şimdi başlamayın"), List.of(tr("Keton 0,6 mmol/L veya üstü. Önce ketonu düşürün, sonra yeniden ölçün.")));
        }
        if (c.glucoseMgDl() > HIGH && ketone == null) {
            return new Advice("stop", tr("Önce keton ölçün"), List.of(tr("Şeker 250 mg/dL'nin üstünde. Keton bilinmeden egzersize başlanmaz.")));
        }
        if (c.glucoseMgDl() < EXERCISE_MIN) {
            return new Advice("stop", tr("Henüz başlamayın"), List.of(
                    tr("10–20 gram karbonhidrat verin."),
                    tr("Şeker 90 mg/dL'nin üstüne çıkıp yükselmeye başlayınca başlayın.")));
        }
        var steps = new ArrayList<String>();
        if (c.glucoseMgDl() > HIGH) {
            steps.add(tr("Keton normal, ama şeker 250 mg/dL'nin üstünde: yalnız hafif egzersiz yapın, ağır egzersizden kaçının."));
        } else if (c.glucoseMgDl() < EXERCISE_COMFORT) {
            steps.add(tr("Koşu, yüzme, bisiklet gibi uzun süren egzersizden önce 10–20 gram karbonhidrat verin."));
        } else {
            steps.add(tr("Şeker başlamak için uygun aralıkta. 30 dakikadan uzun sürecekse karbonhidrat hazır bulundurun."));
        }
        if (c.falling()) steps.add(tr("Şeker düşüyor: başlamadan hemen önce yeniden bakın, 90 mg/dL'nin altına inerse başlamayın."));
        if (c.loop()) {
            steps.add(tr("Otomatik modda egzersiz sırasında şeker 126 mg/dL'nin altına inerse az az verin: ok yataysa 3–6 gram, düşüyorsa 9–12 gram."));
        }
        steps.add(tr("Egzersiz sırasında şeker 90 mg/dL'nin altına inerse durun ve karbonhidrat verin."));
        steps.add(tr("Şeker 24 saat sonrasına kadar, en çok da gece düşebilir. Yatmadan önce ve gece kontrol edin."));
        return new Advice(c.falling() || c.glucoseMgDl() > HIGH || c.glucoseMgDl() < EXERCISE_COMFORT ? "caution" : "ok", tr("Başlanabilir"), steps);
    }

    /** Okul ve bakıcı için kart metni. Kilo yoksa miktar yerine kural yazılır. */
    static List<CardSection> card(BigDecimal weightKg) {
        var sugar = weightKg == null ? tr("Kilo başına 0,3 gram hızlı şeker")
                : tr("{0} gram hızlı şeker", weightKg.multiply(SUGAR_PER_KG).setScale(0, RoundingMode.HALF_UP));
        return List.of(
                new CardSection(tr("Şeker 70 mg/dL veya altındaysa ya da titreme, terleme, solukluk, dalgınlık varsa"), List.of(
                        tr("{0} verin: meyve suyu, kesme şeker veya glukoz tableti. Ölçemiyorsanız düşük kabul edin.", sugar),
                        tr("15 dakika sonra yeniden ölçün. Hâlâ düşükse aynı miktarı yineleyin."),
                        tr("Yalnız bırakmayın ve aileyi arayın."))),
                new CardSection(tr("Bayılma veya kasılma varsa"), List.of(
                        tr("Ağızdan hiçbir şey vermeyin, yan yatırın."),
                        tr("Eğitim almış ve ailenin onay verdiği kişi glukagon uygular."),
                        tr("112'yi arayın, sonra aileyi arayın."))),
                new CardSection(tr("Şeker üst üste iki ölçümde 250 mg/dL'nin üstündeyse"), List.of(
                        tr("Aileyi arayın, su verin, ağır egzersiz yaptırmayın."),
                        tr("Bulantı, kusma veya karın ağrısı varsa aileyi hemen arayın. Hızlı soluma veya uyku hâli varsa 112'yi arayın."))));
    }
}
