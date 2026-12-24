package org.bakimgunlugu.community;

import static org.bakimgunlugu.community.Texts.tr;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Yayımlanmadan önceki süzgeç. Yalnız açık durumları yakalar; asıl denetim bildirim ve denetçidir.
 * İletişim bilgisi yazılamaz: üyelerin özelden buluşması, özellikle çocuklar için en büyük tehlikedir.
 */
@Component
class PostRules {
    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS;
    private static final Pattern CONTACT = Pattern.compile("https?://|www\\.|\\b[\\w-]+\\.(com|net|org|gov|edu|io|tr|app|gg)\\b|[\\w.+-]+@[\\w-]+|(?<!\\w)@\\w{3,}"
            + "|(?<!\\d)(\\+?90|0)?[\\s.(-]*5\\d{2}[\\s.)-]*\\d{3}[\\s.-]*\\d{2}[\\s.-]*\\d{2}(?!\\d)|\\+\\d[\\d\\s.-]{8,}\\d", FLAGS);
    private static final Pattern OTHER_APPS = Pattern.compile("\\b(whats?app|vatsap|telegram|instagram|insta|snap(chat)?|discord|tiktok|facebook|dm(den|'den)?)", FLAGS);
    private static final Pattern SALE = Pattern.compile("\\b(satılık|satıyorum|satarım|satın alırım|satılır)", FLAGS);
    private static final Pattern URGENT = Pattern.compile("\\b(kus(uyor|tu|ma|up)|keton\\w*\\s+(yüksek|çok|var|çıktı|artı)|bayıl(dı|mış|mak üzere|acak)|bilinci|kendinde değil|uyanmıyor|uyandıramı|nöbet geçir|havale"
            + "|nefes al(amıyor|amıyorum|makta)|intihar|kendime zarar|canıma kıy|ölmek isti|yaşamak istemi)", FLAGS);
    private static final Pattern DOSE = Pattern.compile("\\d\\s*(ünite|unite|iu|ü|u)(\\b|(?=[' ’]))", FLAGS);

    private final Pattern banned;

    PostRules() {
        try (var file = new ClassPathResource("yasakli-kelimeler.txt").getInputStream()) {
            banned = Pattern.compile(new String(file.readAllBytes(), StandardCharsets.UTF_8).lines().map(String::strip).filter(l -> !l.isEmpty() && !l.startsWith("#"))
                    .map(Pattern::quote).collect(Collectors.joining("|", "\\b(", ")")), FLAGS);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    record Marks(boolean urgent, boolean dose) {}

    /** notUrgent: kişi acil durum uyarısını gördü ve acil olmadığını söyledi. */
    Marks check(String text, Space space, boolean notUrgent) {
        var plain = bothCases(text);
        // Acil durum önce gelir: başka bir kural yüzünden uyarı görülmeden geçilmesin.
        var urgent = URGENT.matcher(plain).find();
        if (urgent && !notUrgent) throw new Refusal(HttpStatus.CONFLICT, "urgent", tr("Yazdığınız acil bir durum olabilir"));
        checkName(text);
        if (space == Space.YOUTH && OTHER_APPS.matcher(plain).find()) throw Refusal.invalid("contact", tr("Başka uygulamaların adı ve hesap bilgisi yazılamaz. Kimseyle uygulama dışında görüşmeye geçmeyin"));
        if (SALE.matcher(plain).find()) throw Refusal.invalid("sale", tr("İlaç, sensör ve malzeme alım satımı yapılamaz"));
        return new Marks(urgent, DOSE.matcher(plain).find());
    }

    void checkName(String text) {
        var plain = bothCases(text);
        if (CONTACT.matcher(plain).find()) throw Refusal.invalid("contact", tr("Bağlantı, e-posta, telefon ve hesap adı yazılamaz. Herkesin güvenliği için görüşme burada kalır"));
        if (banned.matcher(plain).find()) throw Refusal.invalid("abuse", tr("Yazınızda hakaret veya tehdit var. Değiştirip yeniden gönderin"));
    }

    /** Türkçede "I" harfinin küçüğü "ı", İngilizcede "i" olur; ikisi de aransın. */
    private static String bothCases(String text) {
        return text.toLowerCase(Locale.ROOT) + "\n" + text.toLowerCase(Locale.of("tr"));
    }
}
