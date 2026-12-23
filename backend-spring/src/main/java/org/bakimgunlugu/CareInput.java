package org.bakimgunlugu;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import org.bakimgunlugu.CareModel.CareRecord;
import org.bakimgunlugu.CareModel.Card;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Bakım bölümüne girilen kayıt. Sınırlar yalnız yazım hatasını yakalar. */
record CareInput(
        String kind, OffsetDateTime at, String item, Integer lastsDays, String site, BigDecimal ketoneMmolL, Boolean vomiting,
        String name, Integer minutes, String test, Integer everyMonths, BigDecimal valuePercent, Integer count, LocalDate expires) {
    private static final Instant EARLIEST = CareRules.instant("2000-01-01T00:00:00+03:00");
    private static final int MAX_NAME = 100;
    private static final int MAX_TEXT = 500;
    private static final int MAX_CONTACTS = 5;

    void check(Instant now) {
        require(at != null, "Tarih ve saat gerekli");
        require(!at.toInstant().isAfter(now), "Kayıt zamanı gelecekte olamaz");
        require(!at.toInstant().isBefore(EARLIEST), "Kayıt tarihi çok eski");
        switch (kind == null ? "" : kind) {
            case "change" -> {
                only(item, lastsDays, site);
                require(Care.ITEMS.containsKey(item == null ? "" : item), "Değiştirilen parça seçilmeli");
                require(within(lastsDays, 1, 365), "Kullanım süresi 1 ile 365 gün arasında olmalı");
                require(site == null || Care.SITES.contains(site) && Care.ON_BODY.contains(item), "Vücut bölgesi geçersiz");
            }
            case "ketone" -> {
                only(ketoneMmolL, vomiting);
                require(between(ketoneMmolL, "0", "10", 1), "Keton 0 ile 10 mmol/L arasında, en çok bir ondalıklı olmalı");
            }
            case "exercise" -> {
                only(name, minutes);
                named();
                require(within(minutes, 1, 1440), "Süre 1 ile 1440 dakika arasında olmalı");
            }
            case "checkup" -> {
                only(test, everyMonths, valuePercent);
                require(Care.TESTS.containsKey(test == null ? "" : test), "Kontrol türü seçilmeli");
                require(within(everyMonths, 1, 120), "Aralık 1 ile 120 ay arasında olmalı");
                require(valuePercent == null || "hba1c".equals(test) && between(valuePercent, "3", "20", 1),
                        "HbA1c yüzde 3 ile 20 arasında, en çok bir ondalıklı olmalı");
            }
            case "supply" -> {
                only(name, item, count, expires);
                named();
                require(item == null || Care.ITEMS.containsKey(item), "Bağlı parça geçersiz");
                require(within(count, 0, 10_000), "Adet 0 ile 10000 arasında olmalı");
            }
            default -> require(false, "Kayıt türü change, ketone, exercise, checkup veya supply olmalı");
        }
    }

    CareRecord record(String id) {
        return new CareRecord(id, kind, CareRules.iso(at.toInstant()), item, lastsDays, site, ketoneMmolL, vomiting,
                name == null ? null : name.strip(), minutes, test, everyMonths, valuePercent, count, expires, true);
    }

    static void check(Card card) {
        require(card.name() == null || card.name().length() <= MAX_NAME, "Ad en çok 100 karakter olmalı");
        require(card.weightKg() == null || between(card.weightKg(), "2", "300", 1), "Kilo 2 ile 300 kg arasında, en çok bir ondalıklı olmalı");
        for (var text : new String[] {card.devices(), card.glucagon(), card.notes()}) {
            require(text == null || text.length() <= MAX_TEXT, "Metin en çok 500 karakter olmalı");
        }
        var contacts = card.contacts() == null ? List.<CareModel.Contact>of() : card.contacts();
        require(contacts.size() <= MAX_CONTACTS, "En çok 5 kişi yazılabilir");
        for (var c : contacts) {
            require(c != null && c.name() != null && !c.name().isBlank() && c.name().length() <= MAX_NAME, "Aranacak kişinin adı gerekli");
            require(c.phone() != null && c.phone().matches("\\+?[0-9 ()-]{3,25}"), "Telefon numarası geçersiz");
        }
    }

    private void named() {
        require(name != null && !name.isBlank() && name.strip().length() <= MAX_NAME, "Ad 1 ile 100 karakter arasında olmalı");
    }

    /** Türün kullanmadığı alan sessizce atılmaz. */
    private void only(Object... allowed) {
        var filled = Stream.of(item, lastsDays, site, ketoneMmolL, vomiting, name, minutes, test, everyMonths, valuePercent, count, expires)
                .filter(Objects::nonNull).count();
        require(filled == Stream.of(allowed).filter(Objects::nonNull).count(), "Bu kayıt türünde başka alan olamaz");
    }

    static boolean within(Integer value, int min, int max) {
        return value != null && value >= min && value <= max;
    }

    static boolean between(BigDecimal value, String min, String max, int decimals) {
        return value != null && value.compareTo(new BigDecimal(min)) >= 0 && value.compareTo(new BigDecimal(max)) <= 0
                && value.stripTrailingZeros().scale() <= decimals;
    }

    static void require(boolean valid, String message) {
        if (!valid) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    /** Egzersize başlamadan önceki durum; saklanmaz. */
    record ExerciseCheck(Integer glucoseMgDl, BigDecimal ketoneMmolL, boolean falling, boolean severeLow, boolean loop) {
        void check() {
            require(within(glucoseMgDl, 20, 600), "Şeker 20 ile 600 mg/dL arasında tam sayı olmalı");
            require(ketoneMmolL == null || between(ketoneMmolL, "0", "10", 1), "Keton 0 ile 10 mmol/L arasında, en çok bir ondalıklı olmalı");
        }
    }

}
