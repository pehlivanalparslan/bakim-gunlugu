package org.bakimgunlugu;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.LocalDate;
import java.util.List;

/** Loop/Trio kurulum yardımcısının API tipleri (contract/openapi.yaml). Apple, GitHub veya imza anahtarı için alan yoktur ve eklenmez. */
final class LoopModel {
    private LoopModel() {}

    /** repository: kişinin kopyasının adı; değiştirilirse projenin kendi güncellemesi bozulur. official: kopyanın alındığı proje. */
    enum App {
        loop("Loop", "LoopWorkspace", "LoopKit/LoopWorkspace"), trio("Trio", "Trio", "nightscout/Trio");

        final String title;
        final String repository;
        final String official;

        App(String title, String repository, String official) {
            this.title = title;
            this.repository = repository;
            this.official = official;
        }
    }

    /** Bir GitHub çalışmasının son durumu. none: hiç çalışmamış; noMac: GitHub'da boş bilgisayar bulunamadığı için düşmüş. */
    enum Run { none, running, ok, failed, noMac }

    /** github: herkese açık hesap veya kuruluş adı. builtOn: kişinin yazdığı derleme günü. Hepsi isteğe bağlıdır. */
    record Input(App app, String github, List<String> done, Boolean accepted, LocalDate builtOn) {}

    /** Şifreli saklanan durum. acceptedAt: uyarının okunduğu an. */
    record Saved(App app, String github, List<String> done, String acceptedAt, LocalDate builtOn, Check check) {
        Saved checked(Check next) {
            return new Saved(app, github, done, acceptedAt, builtOn, next);
        }
    }

    /** GitHub'ın herkese açık yanıtından okunan. fork: ok, missing (yok ya da gizli) veya other (resmî projenin kopyası değil). */
    record Check(String at, String fork, Run validate, Run identifiers, Run build, String builtAt) {}

    record Link(String name, String url) {}

    /** status: done, next (sıradaki), open, running veya failed. by: github (okundu) veya self (kişi işaretledi); bitmediyse yoktur. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Step(String code, String title, List<String> lines, List<Link> links, String status, String by, String message) {}

    record Choice(App code, String name, String about) {}

    record Device(String name, String loop, String trio, String note) {}

    record Devices(String title, List<Device> items) {}

    /** status: ok, soon (30 gün), urgent (7 gün) veya expired. by: github ya da self. */
    record Build(LocalDate builtOn, LocalDate expiresOn, long daysLeft, String status, String by) {}

    /** steps, uyarı onaylanıp uygulama seçilene kadar boştur. done: kişinin işaretledikleri; istemci kaydederken geri gönderir. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record LoopView(List<String> warnings, boolean accepted, List<Choice> apps, List<Devices> devices, App app, String github, List<String> done, List<Step> steps,
            String checkedAt, Build build, LocalDate builtOn, String note) {}
}
