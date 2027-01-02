package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.trKey;
import static org.bakimgunlugu.Texts.trOf;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.List;
import java.util.Locale;

/** Bir kişiye ayrı ayrı verilebilen izinler. Günlük sahibinin hepsi vardır. */
enum Permission {
    GLUCOSE(trKey("Şeker değerleri"), trKey("Bugünün sensör ve parmak ucu ölçümleri"), false),
    INSULIN(trKey("İnsülin"), trKey("Bugünün dozları ve toplamı"), false),
    MEALS(trKey("Öğünler"), trKey("Bugünün öğünleri ve karbonhidratı"), false),
    HISTORY(trKey("Geçmiş günler"), trKey("Paylaşılan türlerin önceki günleri. Şeker, insülin ve öğün de açıksa rapor"), false),
    CARD(trKey("Okul ve acil durum kartı"), trKey("Kart, acil durum adımları ve telefonlar"), false),
    CARE(trKey("Bakım kayıtları"), trKey("Sensör, set, malzeme, keton, egzersiz ve kontroller"), false),
    HEALTH(trKey("Belgeler ve sağlık verileri"), trKey("Tıbbi belgeler, tahliller ve ölçümler"), false),
    TASKS(trKey("Bakım görevleri"), trKey("Kendisiyle paylaşılan görevleri görür, üstlenir ve bildirir"), true),
    WRITE(trKey("Kayıt ekleme ve silme"), trKey("Görebildiği bölümlere kayıt ekler, düzeltir ve siler"), true),
    DOSE(trKey("Şimdi ne yapmalı?"), trKey("Doz hesabını ve doz ayarlarını görür"), true, GLUCOSE, INSULIN, MEALS),
    SETTINGS(trKey("Ayarları değiştirme"), trKey("Hedef aralığı ve doz ayarlarını değiştirir"), true, GLUCOSE, INSULIN, MEALS, DOSE),
    FEED(trKey("Aile akışı"), trKey("Ortak akışı görür ve mesaj yazar. Akışta yalnız görebildiği türlerin kayıtları çıkar"), true),
    SHARING(trKey("Paylaşımı yönetme"), trKey("Kişi ekler, izinleri daraltır, erişimi bitirir ve erişim geçmişini görür"), true);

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
        return new Info(this, trOf(title), trOf(description), action, needs);
    }
}
