package org.bakimgunlugu.community;

import static org.bakimgunlugu.community.Texts.tr;

import java.time.Instant;
import java.time.LocalDate;

/** Topluluk üyesi. `name` takma addır; gerçek ad istenmez. */
record Member(String id, String name, String adultFrom, boolean moderator, long suspendedUntil, String suspendedReason, String textsVersion) {
    /** Yaş dolunca üye kendiliğinden yetişkin alanına geçer. */
    boolean adult(Instant now) {
        return !LocalDate.ofInstant(now, Launch.TURKEY).isBefore(LocalDate.parse(adultFrom));
    }

    /** Denetçi alanı seçer; diğerleri ne isterse istesin yalnız kendi alanını görür. */
    Space space(String asked, Instant now) {
        if (moderator) return Space.of(asked);
        return adult(now) ? Space.ADULT : Space.YOUTH;
    }

    boolean suspended(Instant now) {
        return now.toEpochMilli() < suspendedUntil;
    }

    void requireModerator() {
        if (!moderator) throw Refusal.forbidden("moderator-only", tr("Bu işlemi yalnız denetçi yapabilir"));
    }

    /** Metinler değişince üye yenisini onaylayana kadar yazamaz. */
    boolean consentNeeded() {
        return !Members.TEXTS.equals(textsVersion);
    }

    void requireActive(Instant now) {
        if (consentNeeded()) throw Refusal.forbidden("consent", tr("Yazmadan önce güncel aydınlatma metnini ve kuralları onaylayın"));
        if (suspended(now)) throw Refusal.forbidden("suspended", tr("Hesabınız askıda olduğu için yazamaz ve toplantıya katılamazsınız"));
    }
}
