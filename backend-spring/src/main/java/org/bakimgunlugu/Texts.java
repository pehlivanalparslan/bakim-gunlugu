package org.bakimgunlugu;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Kullanıcıya gösterilen metinler. Türkçe metin anahtardır; çeviriler contract/i18n içindedir ve web, Android, iPhone aynı dosyayı okur.
 * Dil isteğe aittir (LanguageFilter). İstek dışında, örneğin arka plan işinde, Türkçedir.
 */
final class Texts {
    private record Choice(String code, String name, String decimal) {}

    private record Language(Choice choice, Map<String, String> texts) {}

    private static final Pattern PLACE = Pattern.compile("\\{(\\d+)(?:\\|([^|{}]*)\\|([^|{}]*))?}");
    private static final Map<String, Language> LANGUAGES = load();
    private static final Language TURKISH = LANGUAGES.get("tr");
    private static final ThreadLocal<Language> CURRENT = ThreadLocal.withInitial(() -> TURKISH);

    private Texts() {}

    /** Çevirisi olmayan metin, yarım kalmasın diye bütünüyle Türkçe yazılır. */
    static String tr(String text, Object... values) {
        return PLACE.matcher(CURRENT.get().texts().getOrDefault(text, text)).replaceAll(m -> {
            var value = String.valueOf(values[Integer.parseInt(m.group(1))]);
            return Matcher.quoteReplacement(m.group(2) == null ? value : value.equals("1") ? m.group(2) : m.group(3));
        });
    }

    /** Sabitlerdeki metni çeviri anahtarı olarak işaretler, çevirmez; gösterilirken trOf ile çevrilir. */
    static String trKey(String text) {
        return text;
    }

    /** trKey ile işaretlenmiş metni isteğin diline çevirir. */
    static String trOf(String key, Object... values) {
        return tr(key, values);
    }

    static Locale locale() {
        return Locale.forLanguageTag(language());
    }

    /** Yalnız gösterimde kullanılır. */
    static String decimal() {
        return CURRENT.get().choice().decimal();
    }

    static String language() {
        return CURRENT.get().choice().code();
    }

    /** Bilinmeyen veya verilmeyen dilde Türkçe kalır. */
    static void use(String code) {
        CURRENT.set(code == null ? TURKISH : LANGUAGES.getOrDefault(code, TURKISH));
    }

    static void clear() {
        CURRENT.remove();
    }

    private static Map<String, Language> load() {
        var json = new JsonMapper();
        var all = new HashMap<String, Language>();
        for (var choice : read(json, "languages", Choice[].class)) {
            var texts = new HashMap<String, String>();
            if (!choice.code().equals("tr")) {
                for (var text : read(json, choice.code(), JsonNode.class).properties()) texts.put(text.getKey(), text.getValue().stringValue());
            }
            all.put(choice.code(), new Language(choice, texts));
        }
        return Map.copyOf(all);
    }

    private static <T> T read(JsonMapper json, String name, Class<T> type) {
        try (var in = new ClassPathResource("i18n/" + name + ".json").getInputStream()) {
            return json.readValue(in, type);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
