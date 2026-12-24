package org.bakimgunlugu;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.List;
import java.util.Locale;

/** Bir kişiye ayrı ayrı verilebilen izinler. Günlük sahibinin hepsi vardır. */
enum Permission {
    GLUCOSE("Şeker değerleri", "Bugünün sensör ve parmak ucu ölçümleri", false),
    INSULIN("İnsülin", "Bugünün dozları ve toplamı", false),
    MEALS("Öğünler", "Bugünün öğünleri ve karbonhidratı", false),
    HISTORY("Geçmiş günler", "Paylaşılan türlerin önceki günleri. Şeker, insülin ve öğün de açıksa rapor", false),
    CARD("Okul ve acil durum kartı", "Kart, acil durum adımları ve telefonlar", false),
    CARE("Bakım kayıtları", "Sensör, set, malzeme, keton, egzersiz ve kontroller", false),
    HEALTH("Belgeler ve sağlık verileri", "Tıbbi belgeler, tahliller ve ölçümler", false),
    TASKS("Bakım görevleri", "Kendisiyle paylaşılan görevleri görür, üstlenir ve bildirir", true),
    WRITE("Kayıt ekleme ve silme", "Görebildiği bölümlere kayıt ekler, düzeltir ve siler", true),
    DOSE("Şimdi ne yapmalı?", "Doz hesabını ve doz ayarlarını görür", true, GLUCOSE, INSULIN, MEALS),
    SETTINGS("Ayarları değiştirme", "Hedef aralığı ve doz ayarlarını değiştirir", true, GLUCOSE, INSULIN, MEALS, DOSE),
    SHARING("Paylaşımı yönetme", "Kişi ekler, izinleri daraltır, erişimi bitirir ve erişim geçmişini görür", true);

    /** İstemciler izin listesini buradan alır; adlar üç uygulamada ayrı ayrı yazılmaz. */
    record Info(Permission code, String name, String description, boolean action, List<Permission> needs) {}

    final String title;
    final String description;
    /** true: bir şey yapma izni; false: yalnız görme izni. */
    final boolean action;
    final List<Permission> needs;

    Permission(String title, String description, boolean action, Permission... needs) {
        this.title = title;
        this.description = description;
        this.action = action;
        this.needs = List.of(needs);
    }

    @JsonValue
    String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    Info info() {
        return new Info(this, title, description, action, needs);
    }
}
