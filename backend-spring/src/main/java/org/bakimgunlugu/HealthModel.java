package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.trOf;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Belgeler ve sağlık verilerinin API tipleri (contract/openapi.yaml). Boş alanlar yazılmaz; eksik bilgi sıfır olmaz. */
final class HealthModel {
    private HealthModel() {}

    /** noticeDays: süre dolmadan kaç gün önce uyarılacağı; süresi olmayan türde yoktur. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record DocumentType(String code, String name, Integer noticeDays, String hint) {
        DocumentType translated() {
            return new DocumentType(code, trOf(name), noticeDays, hint == null ? null : trOf(hint));
        }
    }

    /** group: growth, vital, lab veya daily. daily günün toplamıdır; lab için rapordaki referans aralığı yazılabilir. */
    record MeasureType(String code, String name, String unit, String group, int decimals, BigDecimal min, BigDecimal max) {
        MeasureType translated() {
            return new MeasureType(code, trOf(name), trOf(unit), group, decimals, min, max);
        }
    }

    record FileInfo(String id, String type, int bytes, String addedAt) {}

    /** noticeDays: kişinin seçtiği uyarı süresi; yoksa türünki geçerlidir. status: ok, soon, expired, undated (bitiş tarihi yok) veya replaced (aynı belgenin yenisi var). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Document(String id, String type, String title, LocalDate issued, LocalDate validUntil, String institution, String notes, Integer noticeDays,
            List<FileInfo> files, String status, Integer daysLeft, Boolean editable) {}

    /** value2 yalnız tansiyonda (küçük) vardır. source: aktarıldığı yer; elle girilende yoktur. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Measure(String id, String type, LocalDate day, BigDecimal value, BigDecimal value2, String name, String unit, BigDecimal low, BigDecimal high,
            String source, Boolean editable) {}

    /** Aynı ölçünün en yeniden eskiye değerleri. range: son değerin rapordaki aralığa göre yeri (below, inside, above). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Series(String type, String name, String unit, String group, BigDecimal average7, String range, List<Measure> values) {}

    record HealthView(LocalDate today, List<DocumentType> documentTypes, List<MeasureType> measureTypes, List<Document> documents, List<Series> series,
            List<String> sources) {}
}
