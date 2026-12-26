package org.bakimgunlugu;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.bakimgunlugu.Glucose.Reading;
import org.bakimgunlugu.ImportFile.Item;
import org.bakimgunlugu.ImportFile.Skip;

/** Satırları denetleyip dosyaya ekler; bütün biçimlerde sınırlar ve "Low", "High" aynı okunur. */
class ImportRows {
    private static final BigDecimal MG_PER_MMOL = new BigDecimal("18.0182");
    private static final BigDecimal MOST_UNITS = new BigDecimal(100), MOST_CARBS = new BigDecimal(500);
    private static final int LOWEST = 20, HIGHEST = 600;
    private static final Instant EARLIEST = CareRules.instant("2000-01-01T00:00:00+03:00");
    /** Sensörün saati bilgisayarınkinden biraz ileri olabilir. */
    private static final int CLOCK_DIFFERENCE_SECONDS = 300;
    /** Clarity bu yazıları hesabın diliyle yazar. */
    private static final List<String> LOW = List.of("low", "lo", "düşük", "niedrig", "tief", "bas", "basse", "bajo", "baja", "basso", "bassa", "baixo", "laag", "lav", "lavt", "låg", "lågt", "matala", "nízká", "niski", "alacsony");
    private static final List<String> HIGH = List.of("high", "hi", "yüksek", "hoch", "haut", "élevé", "élevée", "alto", "alta", "hoog", "høj", "høy", "høyt", "hög", "högt", "korkea", "vysoká", "wysoki", "magas");

    private final ImportFile file;
    private final ImportDates dates;
    private final Instant now;

    ImportRows(ImportFile file, ImportDates dates, Instant now) {
        this.file = file;
        this.dates = dates;
        this.now = now;
    }

    /** Zamanı kullanılamayan satır sayılır ve boş döner. */
    Optional<Instant> time(String text) {
        var at = dates.at(text).filter(t -> !t.isBefore(EARLIEST));
        if (at.isEmpty()) file.skip(Skip.TIME);
        else if (at.get().isAfter(now.plusSeconds(CLOCK_DIFFERENCE_SECONDS))) {
            file.skip(Skip.FUTURE);
            return Optional.empty();
        }
        return at;
    }

    void sensor(Instant at, String text, boolean mmol) {
        var value = glucose(text, mmol);
        if (value == null) {
            file.skip(Skip.VALUE);
            return;
        }
        if (number(text) == null) {
            if (value == ImportFile.BELOW_RANGE) file.low++;
            else file.high++;
        }
        file.readings.add(new Reading(at, value, file.source));
    }

    void fingerstick(Instant at, String text, boolean mmol) {
        // Ölçüm cihazının sınırı sensörünkinden farklıdır; "LO" yazan parmak ucuna sayı uydurulmaz.
        var value = number(text) == null ? null : glucose(text, mmol);
        if (value == null) file.skip(Skip.VALUE);
        else file.items.add(Item.fingerstick(at, value));
    }

    void meal(Instant at, String grams) {
        var value = number(grams);
        if (value != null && value.signum() == 0) return;
        if (value == null || value.compareTo(MOST_CARBS) > 0) file.skip(Skip.VALUE);
        else file.items.add(Item.meal(at, value));
    }

    void dose(Instant at, String delivery, String requested, String given, String kind) {
        var units = number(given);
        var asked = number(requested);
        if (units == null || units.compareTo(MOST_UNITS) > 0) file.skip(Skip.VALUE);
        else if (units.signum() == 0) file.skip(Skip.NOTHING_GIVEN);
        else file.items.add(Item.dose(at, delivery, asked, units, kind));
    }

    /** Verildiği yazan ama miktarı yazmayan doz: toplamda "miktarı bilinmiyor" diye görünür. */
    void unknownDose(Instant at, String delivery, String kind) {
        file.items.add(Item.dose(at, delivery, null, null, kind));
    }

    /** mg/dL; "Low" 39, "High" 401. Okunamıyorsa null. */
    private static Integer glucose(String text, boolean mmol) {
        var word = text.toLowerCase(Locale.ROOT).replace("i̇", "i");
        if (LOW.contains(word) || word.startsWith("<") || word.startsWith("below")) return ImportFile.BELOW_RANGE;
        if (HIGH.contains(word) || word.startsWith(">") || word.startsWith("above")) return ImportFile.ABOVE_RANGE;
        var value = number(text);
        if (value == null) return null;
        var mgDl = (mmol ? value.multiply(MG_PER_MMOL) : value).setScale(0, RoundingMode.HALF_UP);
        return mgDl.compareTo(BigDecimal.valueOf(LOWEST)) < 0 || mgDl.compareTo(BigDecimal.valueOf(HIGHEST)) > 0 ? null : mgDl.intValueExact();
    }

    /** Virgül de nokta da ondalık ayırıcıdır; ikisi birden varsa okunmaz. Eksi veya sayı olmayan metin null. */
    static BigDecimal number(String text) {
        return text.matches("\\d{1,6}([.,]\\d{1,9})?") ? new BigDecimal(text.replace(',', '.')) : null;
    }
}
