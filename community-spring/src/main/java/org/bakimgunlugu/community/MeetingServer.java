package org.bakimgunlugu.community;

import java.util.List;

/** Sesi taşıyan sunucu. Kendi sunucumuzdaki LiveKit ile LiveKit Cloud aynı arayüzü kullanır; başka bir hizmet buraya eklenir. */
interface MeetingServer {
    boolean ready();

    String browserUrl();

    void create(String meeting, int people);

    /** Yalnız mikrofon izni veren, kısa ömürlü giriş belgesi. */
    String ticket(String meeting, Member member);

    /** Odadaki kişilerin üye kimlikleri. */
    List<String> people(String meeting);

    void remove(String meeting, String member);

    void delete(String meeting);
}
