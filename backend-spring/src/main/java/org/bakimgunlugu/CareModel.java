package org.bakimgunlugu;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Bakım bölümünün API tipleri (contract/openapi.yaml). Boş alanlar yazılmaz; eksik bilgi sıfır olmaz. */
final class CareModel {
    private CareModel() {}

    /** Saklanan kayıt. Hangi alanların dolu olacağı kind'a bağlıdır; CareInput denetler. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record CareRecord(
            String id, String kind, String at, String item, Integer lastsDays, String site, BigDecimal ketoneMmolL,
            Boolean vomiting, String name, Integer minutes, String test, Integer everyMonths, BigDecimal valuePercent,
            Integer count, LocalDate expires, Boolean editable) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Device(String item, String recordId, String changedAt, String dueAt, String site, String status) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Site(String site, String lastUsedAt) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Supply(String recordId, String name, String item, int remaining, Integer daysLeft, LocalDate expires, String status) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Checkup(String test, int everyMonths, String recordId, LocalDate last, LocalDate next, BigDecimal valuePercent, String status) {}

    /** Bir duruma göre yapılacaklar. level: ok, caution, stop veya emergency. */
    record Advice(String level, String title, List<String> steps) {}

    record Ketone(String recordId, String at, BigDecimal ketoneMmolL, boolean remeasureDue, Advice advice) {}

    record Contact(String name, String phone) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Card(String name, BigDecimal weightKg, String devices, String glucagon, String notes, List<Contact> contacts) {}

    record CardSection(String title, List<String> steps) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record CardView(Card card, List<CardSection> sections) {}

    record Todo(String level, String text) {}

    /** Telefonun kuracağı bildirim. id aynı iş için değişmez; kayıt değişince yeni zamanı eskisinin yerine geçer. */
    record Reminder(String id, String at, String title, String text) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record CareView(
            String now, List<Todo> todos, List<Device> devices, List<Site> sites, String nextSite, List<Supply> supplies,
            List<Checkup> checkups, Ketone ketone, String lowWatchUntil, CardView card, List<CareRecord> records, List<Reminder> reminders) {}
}
