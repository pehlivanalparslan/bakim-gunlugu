package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Telefonun bir sensör kaynağından okuyup gönderdiği ölçümler. */
record GlucoseInput(String source, List<Reading> readings) {
    record Reading(OffsetDateTime at, BigDecimal mgDl) {}

    static final int MAX_READINGS = 2000;
    private static final int MAX_SOURCE = 50;
    private static final Instant EARLIEST = CareRules.instant("2000-01-01T00:00:00+03:00");
    /** Sensörün saati bilgisayarınkinden biraz ileri olabilir. */
    private static final Duration CLOCK_DIFFERENCE = Duration.ofMinutes(5);
    private static final BigDecimal LOWEST = new BigDecimal(20), HIGHEST = new BigDecimal(600);

    void check(Instant now) {
        require(source != null && !source.isBlank() && source.length() <= MAX_SOURCE, tr("Kaynak adı 1 ile 50 karakter arasında olmalı"));
        require(readings != null && !readings.isEmpty() && readings.size() <= MAX_READINGS, tr("Bir istekte 1 ile 2000 ölçüm olmalı"));
        for (var r : readings) {
            require(r != null && r.at() != null, tr("Ölçüm zamanı gerekli"));
            var at = r.at().toInstant();
            require(!at.isAfter(now.plus(CLOCK_DIFFERENCE)), tr("Ölçüm zamanı gelecekte olamaz; telefonun ve bilgisayarın saatini kontrol edin"));
            require(!at.isBefore(EARLIEST), tr("Ölçüm tarihi çok eski"));
            require(r.mgDl() != null && r.mgDl().compareTo(LOWEST) >= 0 && r.mgDl().compareTo(HIGHEST) <= 0
                    && r.mgDl().stripTrailingZeros().scale() <= 0, tr("Ölçüm 20 ile 600 mg/dL arasında tam sayı olmalı"));
        }
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
