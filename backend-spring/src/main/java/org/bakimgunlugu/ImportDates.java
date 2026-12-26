package org.bakimgunlugu;

import com.fasterxml.jackson.annotation.JsonValue;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Dosyadaki yerel tarihler; saat dilimi yazmadığı için Türkiye saati sayılır. "03-04-2026" gibi yazımda gün ve ayın sırası
 * dosyanın bütün tarihlerinden çıkarılır. Çıkmıyorsa tahmin edilmez: yanlış sıra dozları başka günlere yazar.
 */
record ImportDates(Order order) {
    enum Order {
        DAY_FIRST("dayFirst"), MONTH_FIRST("monthFirst");

        private final String code;

        Order(String code) {
            this.code = code;
        }

        @JsonValue
        String code() {
            return code;
        }

        static Order of(String code) {
            return Stream.of(values()).filter(o -> o.code.equals(code)).findFirst().orElse(null);
        }
    }

    /** Sıra dosyadan anlaşılamadı; iki okuyuşun ilk ve son günü kişiye gösterilir. */
    static class Ambiguous extends RuntimeException {
        final transient List<String> texts;

        Ambiguous(List<String> texts) {
            super("Gün ve ayın sırası belirsiz");
            this.texts = texts;
        }
    }

    private static final Pattern YEAR_FIRST = Pattern.compile("(\\d{4})[-/.](\\d{1,2})[-/.](\\d{1,2})[T ]+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?.*");
    private static final Pattern YEAR_LAST = Pattern.compile("(\\d{1,2})[-/.](\\d{1,2})[-/.](\\d{4}|\\d{2}),?\\s+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?\\s*([AaPp])?\\.?[Mm]?\\.?");

    static ImportDates of(List<String> texts, Order asked, Instant now) {
        var short_ = texts.stream().filter(t -> YEAR_LAST.matcher(t).matches()).distinct().toList();
        if (short_.isEmpty()) return new ImportDates(Order.DAY_FIRST);
        var possible = Stream.of(Order.values()).filter(o -> short_.stream().allMatch(t -> new ImportDates(o).at(t).isPresent())).toList();
        // İki sıra da geçerliyse geleceğe düşen okuyuş yanlıştır.
        if (possible.size() == 2) {
            var past = possible.stream().filter(o -> short_.stream().noneMatch(t -> new ImportDates(o).at(t).orElseThrow().isAfter(now))).toList();
            if (!past.isEmpty()) possible = past;
        }
        if (possible.size() == 1) return new ImportDates(possible.getFirst());
        if (asked != null) return new ImportDates(asked);
        throw new Ambiguous(short_);
    }

    /** Okunamayan veya takvimde olmayan tarih boştur. */
    Optional<Instant> at(String text) {
        try {
            var m = YEAR_FIRST.matcher(text);
            if (m.matches()) return time(number(m.group(1)), number(m.group(2)), number(m.group(3)), number(m.group(4)), m.group(5), m.group(6));
            m = YEAR_LAST.matcher(text);
            if (!m.matches()) return Optional.empty();
            int first = number(m.group(1)), second = number(m.group(2)), year = number(m.group(3)), hour = number(m.group(4));
            if (m.group(7) != null) {
                if (hour < 1 || hour > 12) return Optional.empty();
                hour = hour % 12 + (m.group(7).equalsIgnoreCase("p") ? 12 : 0);
            }
            var dayFirst = order == Order.DAY_FIRST;
            return time(year < 100 ? 2000 + year : year, dayFirst ? second : first, dayFirst ? first : second, hour, m.group(5), m.group(6));
        } catch (DateTimeException e) {
            return Optional.empty();
        }
    }

    private static Optional<Instant> time(int year, int month, int day, int hour, String minute, String second) {
        return Optional.of(LocalDateTime.of(year, month, day, hour, number(minute), second == null ? 0 : number(second)).toInstant(CareRules.TURKEY));
    }

    private static int number(String digits) {
        return Integer.parseInt(digits);
    }
}
