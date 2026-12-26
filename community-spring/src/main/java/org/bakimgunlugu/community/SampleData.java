package org.bakimgunlugu.community;

import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Uydurma kişiler ve yazılar. Hiçbiri gerçek bir kişiye ait değildir. */
@Component
@ConditionalOnBooleanProperty("community.samples")
class SampleData implements ApplicationRunner {
    private final JdbcClient db;
    private final Members members;
    private final Launch launch;
    private final Clock clock;

    SampleData(JdbcClient db, Members members, Launch launch, Clock clock) {
        this.db = db;
        this.members = members;
        this.launch = launch;
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) {
        var adult = "2000-01-01";
        person("nar", "Nar", adult, true);
        person("papatya", "Papatya", adult, false);
        person("lodos", "Lodos", adult, false);
        person("zeytin", "Zeytin", adult, false);
        var sensor = post(Space.ADULT, "question", null, "lodos", "devices", "Sensör yapıştırıcısı denizde çıkıyor", "Yazın denize girince ikinci günde kenarları kalkıyor. Siz ne yapıyorsunuz?", 26);
        post(Space.ADULT, "answer", sensor, "papatya", null, null, "Ben üstüne suya dayanıklı bant yapıştırıyorum. Takmadan önce cildin tamamen kuru olması çok fark etti.", 25);
        post(Space.ADULT, "answer", sensor, "zeytin", null, null, "Bende bant alerji yaptı, onun yerine kol bandı kullanıyorum.", 20);
        var school = post(Space.ADULT, "question", null, "papatya", "school", "Öğretmene neyi anlatmalıyım?", "Kızım bu yıl okula başlıyor. İlk toplantıda öğretmene en önemli olarak neyi anlattınız?", 7);
        post(Space.ADULT, "answer", school, "nar", null, null, "Düşük şekerin belirtilerini, şekerin nerede durduğunu ve kimi arayacağını tek sayfaya yazmak işe yarıyor.", 5);
        post(Space.ADULT, "question", null, "zeytin", "travel", "Uçakta insülini nasıl taşıyorsunuz?", "Güvenlikte sorun yaşayan oldu mu? İlk uzun yolculuğum olacak.", 3);
        post(Space.ADULT, "message", null, "lodos", null, null, "Herkese iyi akşamlar", 1);
        post(Space.ADULT, "message", null, "nar", null, null, "Hoş geldiniz. Bir süre buradayım, sohbet açık.", 1);
        db.sql("INSERT INTO meeting (id, title, about, starts_at, state) VALUES (:id, 'Aileler buluşması', 'Okula dönüş üzerine sesli sohbet. İsteyen yalnız dinler.', :at, 'planned')")
                .param("id", UUID.randomUUID().toString()).param("at", clock.instant().plus(Duration.ofHours(1)).toEpochMilli()).update();
        if (!launch.youth()) return;
        person("mavi", "Mavi", members.today().plusYears(2).toString(), false);
        person("bulut", "Bulut", members.today().plusYears(1).toString(), false);
        var match = post(Space.YOUTH, "question", null, "bulut", "sport", "Maçtan önce arkadaşlarınıza söylüyor musunuz?", "Takımda kimse bilmiyor. Söylemek istiyorum ama nasıl başlayacağımı bilmiyorum.", 9);
        post(Space.YOUTH, "answer", match, "mavi", null, null, "Ben önce antrenöre söyledim, sonra o yanımdayken takıma anlattım. Kimse garipsemedi.", 8);
    }

    private void person(String id, String name, String adultFrom, boolean moderator) {
        members.add(id, name, null, adultFrom, moderator);
    }

    private String post(Space space, String kind, String question, String author, String topic, String title, String body, int hoursAgo) {
        var id = UUID.randomUUID().toString();
        db.sql("INSERT INTO post (id, kind, space, question_id, author_id, topic, title, body, created_at) VALUES (:id, :kind, :space, :question, :author, :topic, :title, :body, :at)")
                .param("id", id).param("kind", kind).param("space", space.name()).param("question", question).param("author", author).param("topic", topic).param("title", title).param("body", body)
                .param("at", clock.instant().minus(Duration.ofHours(hoursAgo)).toEpochMilli()).update();
        return id;
    }
}
