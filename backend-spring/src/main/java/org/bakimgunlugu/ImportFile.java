package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;
import static org.bakimgunlugu.Texts.trKey;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.bakimgunlugu.Glucose.Reading;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Bir dışa aktarma dosyasından okunanlar. Alınmayan her satır nedeniyle sayılır; hiçbir kayıt sessizce atlanmaz. */
final class ImportFile {
    static final String CLARITY = "Dexcom Clarity", LIBREVIEW = "LibreView", CARELINK = "CareLink";
    /** Aynı an birden çok dosyada varsa baştaki geçerlidir. */
    static final List<String> SOURCES = List.of(CLARITY, LIBREVIEW, CARELINK);
    /** Sensör 40–400 dışında sayı vermez; canlı kaynaklar gibi 39 ve 401 yazılır. */
    static final int BELOW_RANGE = 39, ABOVE_RANGE = 401;

    /** Alınmayan satırların nedenleri. */
    enum Skip {
        TIME(trKey("satırın zamanı okunamadı")),
        FUTURE(trKey("kaydın zamanı gelecekte")),
        VALUE(trKey("kaydın değeri okunamadı veya sınırların dışında")),
        INSULIN_KIND(trKey("insülin kaydında hızlı mı, uzun etkili mi olduğu yazmıyor")),
        UNDELIVERED(trKey("bolusta istenen miktar var, verilen miktar yok")),
        NOTHING_GIVEN(trKey("bolusta hiç insülin verilmemiş")),
        BASAL(trKey("bazal hız satırı; dosya verilen miktarı yazmadığı için bazal toplama girmez")),
        AUTO_INSULIN(trKey("günlük otomatik insülin toplamı; tek tek doz olmadığı için alınmaz")),
        EXCHANGES(trKey("karbonhidrat gram değil, değişim olarak yazılmış")),
        SENSOR_ERROR(trKey("satırda sensör değer vermemiş")),
        KETONE(trKey("keton ölçümü; Bakım bölümünden ekleyebilirsiniz")),
        NOTE(trKey("not"));

        final String text;

        Skip(String text) {
            this.text = text;
        }
    }

    /**
     * Öğün, parmak ucu veya doz. units yoksa verilen miktar bilinmiyordur, sıfır değildir.
     * kind: kaynağın türü; insülini kendisi ayarlayan pompada "loop".
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Item(String type, Instant at, Integer mgDl, BigDecimal carbsG, String delivery, BigDecimal requested, BigDecimal units, String kind) {
        static Item fingerstick(Instant at, int mgDl) {
            return new Item("fingerstick", at, mgDl, null, null, null, null, "meter");
        }

        static Item meal(Instant at, BigDecimal carbsG) {
            return new Item("meal", at, null, carbsG, null, null, null, "manual");
        }

        static Item dose(Instant at, String delivery, BigDecimal requested, BigDecimal units, String kind) {
            return new Item("insulin", at, null, null, delivery, requested, units, kind);
        }
    }

    final String source;
    /** Dosyada yazan ad; yanlış kişinin dosyası fark edilsin diye gösterilir, saklanmaz. */
    String person;
    final List<Reading> readings = new ArrayList<>();
    final List<Item> items = new ArrayList<>();
    final Map<Skip, Integer> skipped = new EnumMap<>(Skip.class);
    /** Sayı yerine "Low" veya "High" yazan ölçümler. */
    int low, high;

    ImportFile(String source) {
        this.source = source;
    }

    void skip(Skip reason) {
        skipped.merge(reason, 1, Integer::sum);
    }

    /** Biçimi dosyanın kendisinden tanır. */
    static ImportFile read(byte[] bytes, ImportDates.Order order, Instant now) {
        var table = CsvTable.read(bytes);
        for (var format : List.of(new CareLinkFile(), new ClarityFile(), new LibreViewFile())) {
            if (format.recognizes(table)) return format.read(table, order, now);
        }
        throw problem(tr("Bu dosya Dexcom Clarity, LibreView veya CareLink CSV dosyasına benzemiyor"));
    }

    static ResponseStatusException problem(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
