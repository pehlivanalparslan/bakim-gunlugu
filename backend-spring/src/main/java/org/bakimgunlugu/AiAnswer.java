package org.bakimgunlugu;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.util.List;

/**
 * Yapay zekanın yorumu veya neden olmadığı. by "rules" ise ekrandaki sonuç yalnız uygulamanın kendi hesabıdır, nedeni note içindedir.
 *
 * @param retry aynı durum için yeniden sormak sonuç verebilir; by "rules" ise anlamlıdır
 * @param basis "Şimdi ne yapmalı?" yanıtındaki basis; ekrandaki farklıysa yorum eskimiştir
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
record AiAnswer(String by, boolean test, String note, String summary, List<String> points, List<Proposal> proposals, boolean retry, String basis) {
    /** Sabit kurallardan geçmiş değer. Kişi seçip uygulamadıkça ayar değişmez. */
    record Proposal(String id, BigDecimal from, BigDecimal to, String reason) {}

    /** İlk soruda kişinin görüp onayladığı bilgi. */
    record View(Assistant.Kind service, boolean on, boolean mayChange, List<String> consent) {}

    record Choice(Boolean on) {}

    /** at: açıldığı veya kapatıldığı an. */
    record Saved(boolean on, String at) {}

    /** Sorulmadı ve bu durum sürdükçe sorulmayacak. */
    static AiAnswer rules(String note, String basis) {
        return new AiAnswer("rules", false, note, null, List.of(), List.of(), false, basis);
    }

    /** Soruldu, gösterilecek yanıt gelmedi. */
    static AiAnswer failed(String note, String basis) {
        return new AiAnswer("rules", false, note, null, List.of(), List.of(), true, basis);
    }
}
