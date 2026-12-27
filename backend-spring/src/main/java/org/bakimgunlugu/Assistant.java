package org.bakimgunlugu;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import java.math.BigDecimal;
import java.util.List;

/**
 * Kayıtları yorumlayan yapay zeka servisi. Buradaki kayıt türleri dışarıya gidebilecek bilginin tamamıdır: kişi, öğün ve kaynak adı,
 * not, kimlik ve tarih yoktur. Dönen metin ve değer AiRules'dan geçmeden gösterilmez.
 */
interface Assistant {
    /** none: servis bağlı değil; test: uydurma yorum, yalnız örnek kipte; claude: Anthropic'in Claude API'si, ücretlidir. */
    enum Kind { none, test, claude }

    record Reading(long minutesAgo, int mgDl) {}

    record Dose(long minutesAgo, double units, double stillActingUnits) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Meal(long minutesAgo, Double carbsG) {}

    /** Son 14 günde o saatteki şeker. */
    record Usual(int hour, int p10MgDl, int medianMgDl, int p90MgDl, int days) {}

    /** ruleTitle ve ruleAction: uygulamanın sabit kurallarla yazdığı ve ekranda duran öneri. activeUnits yoksa bilinmiyordur. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record NowData(String localTime, int glucoseMgDl, Double changePerMinute, Integer targetMgDl, Double activeUnits, boolean automaticInsulin,
            String ruleTitle, String ruleAction, List<Reading> readings, List<Dose> insulin, List<Meal> meals, List<Usual> usual) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Sample(long daysAgo, String time, Double carbsG, double units, int startMgDl, int endMgDl, Double value) {}

    /** calculated ve offer: uygulamanın kendi hesabı; offer yoksa değer önerilemez, nedeni text içindedir. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Ratio(String id, String title, String unit, BigDecimal current, BigDecimal calculated, BigDecimal offer, String text, List<Sample> records) {}

    record Unused(String reason, int count) {}

    record EstimateData(int days, List<Ratio> ratios, List<Unused> unused, List<Usual> usual) {}

    record NowNote(
            @JsonPropertyDescription("Şu an ne olduğunu ve ne yapmanın uygun olacağını anlatan en çok iki cümle") String summary,
            @JsonPropertyDescription("En çok üç kısa madde: neye bakmalı, ne zaman yeniden bakmalı, kayıtlardaki hangi örüntü bunu düşündürüyor") List<String> points) {}

    record Proposed(
            @JsonPropertyDescription("Satırın id değeri") String id,
            @JsonPropertyDescription("Önerilen değer, satırın biriminde") double value,
            @JsonPropertyDescription("Hangi kayıtların bunu düşündürdüğü, en çok iki cümle") String reason) {}

    record EstimateNote(
            @JsonPropertyDescription("Kayıtların K/İ ve İDF hakkında ne gösterdiği, en çok üç cümle") String summary,
            @JsonPropertyDescription("En çok dört kısa madde: örüntüler, kuşkulu kayıtlar, daha iyi sonuç için ne yazılmalı") List<String> points,
            @JsonPropertyDescription("Yalnız offer alanı olan satırlar için; değişiklik gerekmiyorsa boş") List<Proposed> proposals) {}

    class Unavailable extends Exception {
        Unavailable(String message) {
            super(message);
        }
    }

    Kind kind();

    NowNote now(NowData data) throws Unavailable;

    EstimateNote estimate(EstimateData data) throws Unavailable;
}
