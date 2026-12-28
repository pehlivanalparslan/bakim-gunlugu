package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import org.bakimgunlugu.CareModel.CareRecord;
import org.bakimgunlugu.CareModel.Card;
import org.bakimgunlugu.CareModel.TripPlan;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Bakım bölümüne girilen kayıt. Sınırlar yalnız yazım hatasını yakalar. */
record CareInput(
        String kind, OffsetDateTime at, String item, Integer lastsDays, String site, BigDecimal ketoneMmolL, Boolean vomiting,
        String name, Integer minutes, String test, Integer everyMonths, BigDecimal valuePercent, Integer count, LocalDate expires,
        String place, String text, Boolean share, LocalDate startsOn, LocalDate endsOn, List<String> done, Boolean severe, TripPlan plan) {
    private static final Instant EARLIEST = CareRules.instant("2000-01-01T00:00:00+03:00");
    /** Tarayıcı milisaniye gönderir, sunucu saniyeye kırpar; cihazların saati de birkaç saniye ayrı olabilir. */
    private static final Duration CLOCK_DIFFERENCE = Duration.ofSeconds(30);
    private static final int MAX_NAME = 100;
    private static final int MAX_TEXT = 500;
    private static final int MAX_CONTACTS = 5;
    private static final int MAX_TRIP_DAYS = 90;
    private static final List<String> ROLES = List.of("responsible", "backup", "trained");

    void check(Instant now) {
        require(at != null, tr("Tarih ve saat gerekli"));
        require(!at.toInstant().isAfter(now.plus(CLOCK_DIFFERENCE)), tr("Kayıt zamanı gelecekte olamaz"));
        require(!at.toInstant().isBefore(EARLIEST), tr("Kayıt tarihi çok eski"));
        switch (kind == null ? "" : kind) {
            case "change" -> {
                only(item, lastsDays, site, place);
                placed();
                require(Care.ITEMS.containsKey(item == null ? "" : item), tr("Değiştirilen parça seçilmeli"));
                require(within(lastsDays, 1, 365), tr("Kullanım süresi 1 ile 365 gün arasında olmalı"));
                require(site == null || Care.SITES.contains(site) && Care.ON_BODY.contains(item), tr("Vücut bölgesi geçersiz"));
            }
            case "ketone" -> {
                only(ketoneMmolL, vomiting);
                require(between(ketoneMmolL, "0", "10", 1), tr("Keton 0 ile 10 mmol/L arasında, en çok bir ondalıklı olmalı"));
            }
            case "exercise" -> {
                only(name, minutes);
                named();
                require(within(minutes, 1, 1440), tr("Süre 1 ile 1440 dakika arasında olmalı"));
            }
            case "checkup" -> {
                only(test, everyMonths, valuePercent);
                require(Care.TESTS.containsKey(test == null ? "" : test), tr("Kontrol türü seçilmeli"));
                require(within(everyMonths, 1, 120), tr("Aralık 1 ile 120 ay arasında olmalı"));
                require(valuePercent == null || "hba1c".equals(test) && between(valuePercent, "3", "20", 1),
                        tr("HbA1c yüzde 3 ile 20 arasında, en çok bir ondalıklı olmalı"));
            }
            case "supply" -> {
                only(name, item, count, expires, place);
                named();
                placed();
                require(item == null || Care.ITEMS.containsKey(item), tr("Bağlı parça geçersiz"));
                require(within(count, 0, 10_000), tr("Adet 0 ile 10000 arasında olmalı"));
            }
            case "sleep" -> {
                only(minutes);
                require(within(minutes, 15, 1440), tr("Uyku süresi 15 dakika ile 24 saat arasında olmalı"));
                require(!at.toInstant().plusSeconds(minutes * 60L).isAfter(now), tr("Uyku kaydı uyanınca eklenir; bitişi gelecekte olamaz"));
            }
            case "note", "question" -> {
                only(text, share);
                require(text != null, tr("Metin 1 ile 500 karakter arasında olmalı"));
                texted();
            }
            case "medicine" -> {
                only(name, text);
                named();
                texted();
            }
            case "hypo" -> {
                only(severe, text);
                texted();
            }
            case "trip" -> {
                only(name, startsOn, endsOn, done, plan);
                named();
                require(startsOn != null && endsOn != null && !endsOn.isBefore(startsOn), tr("Dönüş günü gidiş gününden önce olamaz"));
                require(!endsOn.isAfter(startsOn.plusDays(MAX_TRIP_DAYS)), tr("Seyahat en çok 90 gün olabilir"));
                planned();
                require(done == null || Trips.CODES.containsAll(done), tr("Listedeki madde geçersiz"));
            }
            default -> require(false, tr("Kayıt türü change, ketone, exercise, checkup, supply, sleep, note, question, trip, medicine veya hypo olmalı"));
        }
    }

    /** Saat farkıyla biraz ileride görünen kayıt [now] anına yazılır; günlükte ileri tarihli kayıt durmaz. */
    CareRecord record(String id, Instant now) {
        var time = at.toInstant().isAfter(now) ? now : at.toInstant();
        return new CareRecord(id, kind, CareRules.iso(time), item, lastsDays, site, ketoneMmolL, vomiting,
                name == null ? null : name.strip(), minutes, test, everyMonths, valuePercent, count, expires, true, place,
                text == null ? null : text.strip(), share, startsOn, endsOn, done, severe, plan);
    }

    static void check(Card card, LocalDate today) {
        require(card.name() == null || card.name().length() <= MAX_NAME, tr("Ad en çok 100 karakter olmalı"));
        require(card.weightKg() == null || between(card.weightKg(), "2", "300", 1), tr("Kilo 2 ile 300 kg arasında, en çok bir ondalıklı olmalı"));
        for (var text : new String[] {card.devices(), card.glucagon(), card.notes(), card.supplies()}) {
            require(text == null || text.length() <= MAX_TEXT, tr("Metin en çok 500 karakter olmalı"));
        }
        require(card.approvedBy() == null || card.approvedBy().length() <= MAX_NAME, tr("Planı onaylayan en çok 100 karakter olmalı"));
        require(card.approvedOn() == null || !card.approvedOn().isAfter(today), tr("Planın onay tarihi gelecekte olamaz"));
        require(card.validUntil() == null || card.approvedOn() == null || !card.validUntil().isBefore(card.approvedOn()),
                tr("Geçerlilik tarihi onay tarihinden önce olamaz"));
        var contacts = card.contacts() == null ? List.<CareModel.Contact>of() : card.contacts();
        require(contacts.size() <= MAX_CONTACTS, tr("En çok 5 kişi yazılabilir"));
        for (var c : contacts) {
            require(c != null && c.name() != null && !c.name().isBlank() && c.name().length() <= MAX_NAME, tr("Aranacak kişinin adı gerekli"));
            require(c.phone() != null && c.phone().matches("\\+?[0-9 ()-]{3,25}"), tr("Telefon numarası geçersiz"));
            require(c.role() == null || ROLES.contains(c.role()), tr("Kişinin görevi geçersiz"));
        }
    }

    private void placed() {
        require(place == null || CareSupplies.PLACES.containsKey(place), tr("Malzemenin yeri geçersiz"));
    }

    private void planned() {
        if (plan == null) return;
        require(plan.country() == null || TravelZones.has(plan.country()), tr("Ülke listede yok"));
        require(plan.zone() == null || plan.country() != null && TravelZones.of(plan.country()).contains(plan.zone()), tr("Saat dilimi bu ülkeye ait değil"));
        require(plan.insulinPerDay() == null || within(plan.insulinPerDay(), 1, 300), tr("Günlük insülin 1 ile 300 ünite arasında olmalı"));
    }

    private void named() {
        require(name != null && !name.isBlank() && name.strip().length() <= MAX_NAME, tr("Ad 1 ile 100 karakter arasında olmalı"));
    }

    private void texted() {
        require(text == null || !text.isBlank() && text.strip().length() <= MAX_TEXT, tr("Metin 1 ile 500 karakter arasında olmalı"));
    }

    /** Türün kullanmadığı alan sessizce atılmaz. */
    private void only(Object... allowed) {
        var filled = Stream.of(item, lastsDays, site, ketoneMmolL, vomiting, name, minutes, test, everyMonths, valuePercent, count, expires,
                        place, text, share, startsOn, endsOn, done, severe, plan)
                .filter(Objects::nonNull).count();
        require(filled == Stream.of(allowed).filter(Objects::nonNull).count(), tr("Bu kayıt türünde başka alan olamaz"));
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
            require(within(glucoseMgDl, 20, 600), tr("Şeker 20 ile 600 mg/dL arasında tam sayı olmalı"));
            require(ketoneMmolL == null || between(ketoneMmolL, "0", "10", 1), tr("Keton 0 ile 10 mmol/L arasında, en çok bir ondalıklı olmalı"));
        }
    }

}
