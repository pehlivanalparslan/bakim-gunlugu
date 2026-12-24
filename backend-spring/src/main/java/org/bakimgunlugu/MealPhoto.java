package org.bakimgunlugu;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/** Fotoğraftaki yiyecekleri ve gramlarını tahmin eden servis. Fotoğraf saklanmaz. */
interface MealPhoto {
    /** İstemciye ne gösterileceğini belirler: fotoğraf düğmesi yok, uydurma sonuç uyarısı, gerçek servis uyarısı. */
    enum Kind { none, test, claude }

    /** @param food tablodaki kimlik; tabloda yoksa null, o zaman carbsPer100g de servisin tahminidir */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Item(String food, String name, double grams, double carbsPer100g, double margin) {}

    class Unavailable extends Exception {
        Unavailable(String message, Throwable cause) {
            super(message, cause);
        }
    }

    Kind kind();

    /** Yiyecek görülmezse liste boştur. */
    List<Item> look(byte[] jpeg) throws Unavailable;
}
