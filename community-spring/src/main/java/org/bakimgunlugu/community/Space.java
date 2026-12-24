package org.bakimgunlugu.community;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

/** Yetişkinler ve 15-17 yaş ayrı alanlardadır; birbirini görmez ve yazışamaz. İki alanı da yalnız denetçiler görür. */
enum Space {
    ADULT, YOUTH;

    @JsonValue
    String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    static Space of(String code) {
        return "youth".equals(code) ? YOUTH : ADULT;
    }
}
