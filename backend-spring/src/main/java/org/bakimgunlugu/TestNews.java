package org.bakimgunlugu;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/** Örnek kipin uydurma başlıkları. Gerçek bir kuruma veya kişiye mal edilmez. */
record TestNews(Kind kind, Instant now) implements NewsSource {
    @Override
    public List<Item> read() {
        return switch (kind) {
            case world -> List.of(
                    item("Örnek haber: Okullarda tip 1 diyabet eğitimi yaygınlaşıyor", "ornek-haber-1", "Örnek Gazete", "tr", 3, false),
                    item("Sample story: New type 1 diabetes screening programme starts", "ornek-haber-2", "Sample News", "en", 9, false),
                    item("Örnek haber: Tip 1 diyabetli sporcular maratonda buluştu", "ornek-haber-3", "Örnek Haber Ajansı", "tr", 30, false),
                    item("Beispiel: Neue Beratungsstelle für Typ-1-Diabetes eröffnet", "ornek-haber-4", "Beispielzeitung", "de", 52, false));
            case research -> List.of(
                    item("Sample study: Automated insulin delivery in adults with type 1 diabetes", "ornek-yayin-1", "Sample Journal", "en", 20, false),
                    item("Sample review: Exercise and glucose in type 1 diabetes", "ornek-yayin-2", "Sample Reviews", "en", 70, false));
            case post -> List.of(
                    item("Örnek video: Sensörü nasıl takıyorum?", "ornek-video", "Örnek hesap", "tr", 26, true),
                    item("Örnek yazı: Tip 1 diyabetle tatil hazırlığım", "ornek-yazi", "Örnek hesap", "tr", 75, false));
        };
    }

    private Item item(String title, String page, String source, String lang, int hoursAgo, boolean video) {
        return new Item(kind, title, "https://example.org/" + page, source, lang, now.minus(Duration.ofHours(hoursAgo)), video);
    }
}
