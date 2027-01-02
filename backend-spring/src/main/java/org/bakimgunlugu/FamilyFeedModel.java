package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/** Aile akışının tipleri (contract/openapi.yaml). Metinler isteğin dilinde hazır gelir. Boş alanlar yazılmaz. */
final class FamilyFeedModel {
    private FamilyFeedModel() {}

    /** stale: ölçüm eski; istemci değeri büyük yazmaz. */
    record Live(int mgDl, String at, boolean stale) {}

    /** Yanıt verilen kayıt veya mesaj. Silindiyse yalnız bunu söyleyen başlık vardır. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Quote(String id, String day, String title, String at) {}

    /**
     * kind: glucose (bir saatin sensör ölçümleri), fingerstick, meal, insulin, task, attention, message.
     * tone: low, high, help, check (toplama katılmayan veya kesinleşmeyen doz). arrivedAt: yalnız geç gelen kayıtta.
     * entry: elle girilen kaydın kimliği; photos onun fotoğraflarıdır. doseLike: mesaj doza benziyor, kayıt değildir.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Item(String id, String kind, String at, String title, String detail, String note, String tone, String by, boolean mine, String arrivedAt,
            String entry, List<String> photos, List<Integer> values, Quote reply, Boolean doseLike, Boolean deletable) {}

    /** readers: akışı açabilen kişiler. hidden: bu kişiyle paylaşılmadığı için akışta olmayan türler. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record View(String day, String today, String now, Live live, List<String> readers, List<String> hidden, List<Item> items) {}

    record ReplyTo(String id, String day) {}

    record MessageInput(String text, ReplyTo replyTo) {}

    record NewsItem(String id, String title) {}

    /** until: sonraki sorguda after olarak gönderilir. */
    record NewsView(String until, List<NewsItem> news) {}

    /** Bildirimin başlığı ayrıntı taşımaz: kilit ekranında miktar, değer veya mesaj metni görünmez. */
    enum News {
        MESSAGE, MEAL, INSULIN, FINGERSTICK, TASK;

        static News ofEntry(String type) {
            return "meal".equals(type) ? MEAL : "insulin".equals(type) ? INSULIN : FINGERSTICK;
        }

        boolean wanted(FamilyFeedStore.Choice choice) {
            return switch (this) {
                case MESSAGE -> choice.messages();
                case TASK -> choice.tasks();
                default -> choice.records();
            };
        }

        String title(String person) {
            return switch (this) {
                case MESSAGE -> tr("{0} aile akışına yazdı", person);
                case MEAL -> tr("{0} öğün ekledi", person);
                case INSULIN -> tr("{0} insülin kaydı ekledi", person);
                case FINGERSTICK -> tr("{0} şeker ölçümü ekledi", person);
                case TASK -> tr("{0} bir bakım görevini güncelledi", person);
            };
        }
    }
}
