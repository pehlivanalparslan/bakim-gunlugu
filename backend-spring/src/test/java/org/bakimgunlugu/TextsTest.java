package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class TextsTest {
    @AfterEach
    void turkish() {
        Texts.clear();
    }

    private static String[] during(String header, String value) throws Exception {
        var request = new MockHttpServletRequest();
        if (header != null) request.addHeader(header, value);
        var seen = new String[2];
        new LanguageFilter().doFilter(request, new MockHttpServletResponse(), (q, r) -> {
            seen[0] = tr("Dil");
            seen[1] = Texts.decimal();
        });
        return seen;
    }

    @Test
    void requestChoosesTheLanguageAndItDoesNotLeakIntoTheNextOne() throws Exception {
        assertEquals("Language .", String.join(" ", during("App-Language", "en")));
        assertEquals("tr", Texts.language());
        assertEquals("Dil ,", String.join(" ", during(null, null)));
    }

    /** Tarayıcı bu başlığı kendiliğinden gönderir; uygulamada seçilen dil değildir. */
    @Test
    void deviceLanguageAndUnknownLanguageAreIgnored() throws Exception {
        assertEquals("Dil", during("Accept-Language", "en")[0]);
        assertEquals("Dil", during("App-Language", "xx")[0]);
    }

    @Test
    void missingTranslationStaysWhollyTurkish() {
        Texts.use("en");
        assertEquals("Çevrilmemiş 3 metin, $1", tr("Çevrilmemiş {0} metin, {1}", 3, "$1"));
        assertEquals("1 reading", tr("{0} {0|reading|readings}", 1));
        assertEquals("2 readings", tr("{0} {0|reading|readings}", 2));
    }
}
