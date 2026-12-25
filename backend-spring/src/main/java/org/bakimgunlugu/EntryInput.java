package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Kullanıcının elle girdiği öğün, parmak ucu şekeri veya uygulanmış doz. delivery yalnız insülindedir; yazılmazsa hızlı etkili (bolus) sayılır. */
record EntryInput(String type, OffsetDateTime effectiveAt, BigDecimal glucoseMgDl, String mealName, BigDecimal carbsG, BigDecimal units, String delivery) {
    private static final Instant EARLIEST = CareRules.instant("2000-01-01T00:00:00+03:00");
    private static final int MAX_NAME = 100;

    /** Sınırlar yalnız yazım hatasını yakalar; değerin tıbben uygun olduğunu göstermez. */
    void check(Instant now) {
        require(effectiveAt != null, tr("Tarih ve saat gerekli"));
        require(!effectiveAt.toInstant().isAfter(now), tr("Kayıt zamanı gelecekte olamaz"));
        require(!effectiveAt.toInstant().isBefore(EARLIEST), tr("Kayıt tarihi çok eski"));
        require(delivery == null || "insulin".equals(type) && List.of("bolus", CareRules.LONG_ACTING).contains(delivery), tr("delivery yalnız insülinde bolus veya longActing olabilir"));
        switch (type == null ? "" : type) {
            case "fingerstick" -> {
                require(between(glucoseMgDl, "20", "600", 0), tr("Şeker 20 ile 600 mg/dL arasında tam sayı olmalı"));
                require(mealName == null && carbsG == null && units == null, tr("Şeker kaydında başka alan olamaz"));
            }
            case "meal" -> {
                require(mealName != null && !mealName.isBlank() && mealName.strip().length() <= MAX_NAME, tr("Öğün adı 1 ile 100 karakter arasında olmalı"));
                require(carbsG == null || between(carbsG, "0", "500", 1), tr("Karbonhidrat 0 ile 500 g arasında, en çok bir ondalıklı olmalı"));
                require(glucoseMgDl == null && units == null, tr("Öğün kaydında başka alan olamaz"));
            }
            case "insulin" -> {
                require(between(units, "0.01", "100", 2), tr("Doz 0,01 ile 100 ünite arasında, en çok iki ondalıklı olmalı"));
                require(glucoseMgDl == null && mealName == null && carbsG == null, tr("İnsülin kaydında başka alan olamaz"));
            }
            default -> require(false, tr("Kayıt türü fingerstick, meal veya insulin olmalı"));
        }
    }

    private static boolean between(BigDecimal value, String min, String max, int decimals) {
        return value != null && value.compareTo(new BigDecimal(min)) >= 0 && value.compareTo(new BigDecimal(max)) <= 0
                && value.stripTrailingZeros().scale() <= decimals;
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
