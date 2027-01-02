package org.bakimgunlugu;

import static org.bakimgunlugu.Permission.*;
import static org.bakimgunlugu.Texts.trKey;
import static org.bakimgunlugu.Texts.trOf;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.List;
import java.util.Locale;

/** Rol yalnız başlangıç izinlerini ve en uzun süreyi belirler; yetkiyi her zaman kişinin kendi izinleri verir. */
enum Role {
    PARENT(trKey("Ebeveyn"), 365, 366, GLUCOSE, INSULIN, MEALS, HISTORY, CARD, CARE, HEALTH, TASKS, WRITE, DOSE, SETTINGS, FEED),
    SELF(trKey("Diyabetli kişi"), 365, 366, GLUCOSE, INSULIN, MEALS, HISTORY, CARD, CARE, HEALTH, TASKS, WRITE, DOSE, SETTINGS, FEED),
    SCHOOL(trKey("Okul"), 120, 366, CARD, TASKS),
    CARER(trKey("Geçici refakatçi"), 2, 31, GLUCOSE, CARD, TASKS);

    record Info(Role code, String name, int days, int maxDays, List<Permission> permissions) {}

    final String title;
    final int days;
    final int maxDays;
    final List<Permission> permissions;

    Role(String title, int days, int maxDays, Permission... permissions) {
        this.title = title;
        this.days = days;
        this.maxDays = maxDays;
        this.permissions = List.of(permissions);
    }

    @JsonValue
    String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    Info info() {
        return new Info(this, trOf(title), days, maxDays, permissions);
    }
}
