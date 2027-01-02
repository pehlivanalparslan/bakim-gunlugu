package org.bakimgunlugu;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

/** Bakım bölümünün API tipleri (contract/openapi.yaml). Boş alanlar yazılmaz; eksik bilgi sıfır olmaz. */
final class CareModel {
    private CareModel() {}

    /** Saklanan kayıt. Hangi alanların dolu olacağı kind'a bağlıdır; CareInput denetler. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record CareRecord(
            String id, String kind, String at, String item, Integer lastsDays, String site, BigDecimal ketoneMmolL,
            Boolean vomiting, String name, Integer minutes, String test, Integer everyMonths, BigDecimal valuePercent,
            Integer count, LocalDate expires, Boolean editable, String place, String text, Boolean share, LocalDate startsOn, LocalDate endsOn,
            List<String> done, Boolean severe, TripPlan plan) {
        CareRecord with(TripPlan known) {
            return new CareRecord(id, kind, at, item, lastsDays, site, ketoneMmolL, vomiting, name, minutes, test, everyMonths, valuePercent,
                    count, expires, editable, place, text, share, startsOn, endsOn, done, severe, known);
        }
    }

    /** country: ISO 3166-1 kodu, Türkiye içindeyse yoktur. zone: IANA saat dilimi. insulinPerDay: kişinin yazdığı günlük toplam ünite; kayıtlardan hesaplanmaz. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record TripPlan(String country, String zone, Boolean flight, Integer insulinPerDay) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Device(String item, String recordId, String changedAt, String dueAt, String site, String status) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Site(String site, String lastUsedAt) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Supply(String recordId, String name, String item, int remaining, Integer daysLeft, LocalDate expires, String status, String place) {}

    /** Bir parçanın bütün yerlerdeki toplamı. finishFrom ve finishTo, yeterli değişim kaydı yoksa boştur; nedeni note içindedir. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Stock(String item, String name, int remaining, LocalDate finishFrom, LocalDate finishTo, String note) {}

    /** need: gereken adet; bilinmiyorsa yoktur. inBag: çantadaki adet; yalnız stoğu izlenen parçada vardır. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record TripItem(String code, String text, Integer need, Integer inBag, boolean done) {}

    /** on: yapılacağı gün. due: günü geldi ve yapılmadı. */
    record TripStep(String code, LocalDate on, String text, boolean done, boolean due) {}

    record Source(String name, String url) {}

    record TripGuide(String title, List<String> lines, List<Source> sources) {}

    /** items: çanta. steps: gün sırasında yapılacaklar. note: kuralların okunduğu gün ve sınırı. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Trip(String recordId, String name, LocalDate startsOn, LocalDate endsOn, int days, String country, String countryName, List<TripItem> items,
            List<TripStep> steps, List<TripGuide> guides, String note) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Checkup(String test, int everyMonths, String recordId, LocalDate last, LocalDate next, BigDecimal valuePercent, String status) {}

    /** Bir duruma göre yapılacaklar. level: ok, caution, stop veya emergency. */
    record Advice(String level, String title, List<String> steps) {}

    record Ketone(String recordId, String at, BigDecimal ketoneMmolL, boolean remeasureDue, Advice advice) {}

    /** role: responsible (sorumlu), backup (yedek) veya trained (eğitimli destek kişisi). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Contact(String name, String phone, String role) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Card(String name, BigDecimal weightKg, String devices, String glucagon, String notes, List<Contact> contacts,
            String supplies, LocalDate approvedOn, String approvedBy, LocalDate validUntil, String updatedAt) {
        Card savedAt(String time) {
            return new Card(name, weightKg, devices, glucagon, notes, contacts, supplies, approvedOn, approvedBy, validUntil, time);
        }
    }

    record CardSection(String title, List<String> steps) {}

    /** status: ok, soon, expired veya undated (geçerlilik tarihi yazılmadı). offlineUntil: telefondaki kopyanın açılabileceği son an. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record CardView(Card card, List<CardSection> sections, String status, String offlineUntil) {}

    record Todo(String level, String text) {}

    /** Telefonun kuracağı bildirim. id aynı iş için değişmez; kayıt değişince yeni zamanı eskisinin yerine geçer. */
    record Reminder(String id, String at, String title, String text) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record CareView(
            String now, List<Todo> todos, List<Device> devices, List<Site> sites, String nextSite, List<Supply> supplies,
            List<Checkup> checkups, Ketone ketone, String lowWatchUntil, CardView card, List<CareRecord> records, List<Reminder> reminders,
            List<Stock> stocks, List<Trip> trips, List<String> hidden) {

        /** Bakım kaydı olmayan hatırlatmalarla birlikte, zaman sırasında. */
        CareView with(List<Reminder> more) {
            if (more.isEmpty()) return this;
            var all = Stream.concat(reminders.stream(), more.stream()).sorted(Comparator.comparing((Reminder r) -> CareRules.instant(r.at())).thenComparing(Reminder::id)).toList();
            return new CareView(now, todos, devices, sites, nextSite, supplies, checkups, ketone, lowWatchUntil, card, records, all, stocks, trips, hidden);
        }

        /** Yalnız paylaşılan bölümler. hidden: care, card; hepsi paylaşılıyorsa yoktur. */
        CareView forPerson(Person person) {
            var care = person.may(Permission.CARE);
            var showCard = person.may(Permission.CARD);
            if (care && showCard) return this;
            var hidden = Stream.of(care ? null : "care", showCard ? null : "card").filter(Objects::nonNull).toList();
            var shownCard = showCard ? card : new CardView(null, List.of(), "undated", null);
            return care ? new CareView(now, todos, devices, sites, nextSite, supplies, checkups, ketone, lowWatchUntil, shownCard, records, reminders, stocks, trips, hidden)
                    : new CareView(now, List.of(), List.of(), List.of(), null, List.of(), List.of(), null, null, shownCard, List.of(), List.of(), List.of(), List.of(), hidden);
        }
    }
}
