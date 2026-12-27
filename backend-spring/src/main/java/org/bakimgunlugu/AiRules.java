package org.bakimgunlugu;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Yapay zekanın yazdığı metnin sabit denetimi. İnsülin miktarı, insülin yapma talimatı ve veride olmayan sayı içeren metin gösterilmez.
 * Metnin doğru olduğunu göstermez; yalnız bilinen tehlikeli biçimleri eler.
 */
final class AiRules {
    private static final int LONGEST = 700;
    private static final Pattern NUMBER = Pattern.compile("\\d+(?:[.,]\\d+)?");
    private static final Pattern UNITS = Pattern.compile("(?iuU)ünite|\\bunits?\\b|\\bi\\.?u\\b|\\d\\s*[uü]\\b|\\bbirim|\\d\\s*(?:insülin|insulin|doz|dose|bolus)");
    /** Emir kipi; "yapmayın" ve "yaptıysanız" serbesttir. */
    private static final Pattern GIVE = Pattern.compile("(?iuU)\\b(?:insülin|bolus|doz|düzeltme|iğne)\\p{L}*\\s+(?:\\p{L}+\\s+){0,2}"
            + "(?:(?:yap|vur|artır|arttır|al)(?:[ıiuü]n(?:[ıi]z)?)?|ver(?:in(?:iz)?)?|(?:uygula|ekle)(?:y[ıi]n(?:[ıi]z)?)?|(?:yap|ver|al|vur)(?:[ıi]l)?(?:mal[ıi]|meli|abilir|ebilir|man[ıi]z|meniz)\\p{L}*)\\b"
            + "|(?<!not )(?<!n't )(?<!n’t )(?<!avoid )\\b(?:take|give|inject|deliver|administer|add|increase|bolus)\\s+(?:[\\p{L}-]+\\s+){0,3}(?:insulin|bolus|dose|correction)\\b");
    /** Süre ve bilinen eşikler. */
    private static final Set<String> COMMON = Set.of("1", "2", "15", "30", "70", "180");

    private AiRules() {}

    /** data: modele giden metin; yorumdaki her sayı orada bulunmalıdır. */
    static boolean allowed(String text, Set<String> numbers) {
        if (text == null || text.isBlank() || text.length() > LONGEST || UNITS.matcher(text).find() || GIVE.matcher(text).find()) return false;
        return numbers.containsAll(numbers(text));
    }

    static Set<String> known(String data) {
        var all = new HashSet<>(COMMON);
        all.addAll(numbers(data));
        return all;
    }

    static Set<String> numbers(String text) {
        var found = new HashSet<String>();
        NUMBER.matcher(text).results().forEach(m -> found.add(plain(new BigDecimal(m.group().replace(',', '.')))));
        return found;
    }

    static String plain(BigDecimal value) {
        return value.signum() == 0 ? "0" : value.stripTrailingZeros().toPlainString();
    }
}
