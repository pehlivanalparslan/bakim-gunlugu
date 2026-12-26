package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Sunucudan gönderilen şeker uyarısının kuralları; iPhone'daki GlucoseAlert.swift ve AlertProfile.swift ile aynıdır.
 * Sınırları ve profilleri kişi telefonda seçer, sunucu yalnız uygular.
 */
record GlucoseAlert(Kind kind, String title, String text) {
    /** Düşük türleri önem sırasıyladır. group: telefondaki bildirimin adı; aynı adla gelen bildirim öncekinin yerine geçer. */
    enum Kind {
        falling("dusuk-seker", 30), low("dusuk-seker", 15), veryLow("dusuk-seker", 5), high("yuksek-seker", 120), dropping("hizli-degisim", 60), rising("hizli-degisim", 60);

        final String group;
        /** Durum sürerken aynı veya daha önemsiz uyarının yeniden gelmesine kadar geçen süre. */
        final Duration again;

        Kind(String group, int minutes) {
            this.group = group;
            again = Duration.ofMinutes(minutes);
        }

        boolean isLow() {
            return this == falling || this == low || this == veryLow;
        }

        /** Yüksek, hızlı değişim ve düşük uyarıları birbirini susturmaz. */
        boolean covers(Kind other) {
            return isLow() && other.isLow() ? ordinal() >= other.ordinal() : this == other;
        }
    }

    /** mg/dL. high veya fast 0 ise o uyarı kapalıdır; highMinutes 0 ise beklemeden çalar. */
    record Limits(int low, int high, int highMinutes, int fast) {
        static final Limits USUAL = new Limits(70, 0, 60, 0);

        boolean valid() {
            return low >= 60 && low <= 100 && (high == 0 || high >= 140 && high <= 400) && highMinutes >= 0 && highMinutes <= 240 && fast >= 0 && fast <= 10;
        }
    }

    enum Profile {day, sleep, school, sport}

    /** Gece yarısından beri dakika. Bitiş dahil değildir ve ertesi güne sarkabilir. */
    record Hours(int from, int to) {
        boolean contains(int minute) {
            return from <= to ? minute >= from && minute < to : minute >= from || minute < to;
        }
    }

    /** until: 1970'ten beri saniye. */
    record Chosen(Profile profile, double until) {}

    record Profiles(Map<Profile, Limits> own, Map<Profile, Hours> timed, Chosen chosen) {
        private static final Duration LONGEST = Duration.ofHours(8);

        Profiles {
            own = own == null ? Map.of() : own;
            timed = timed == null ? Map.of() : timed;
        }

        boolean valid() {
            return own.values().stream().allMatch(l -> l != null && l.valid()) && timed.values().stream().allMatch(h -> h != null);
        }

        Limits at(Instant now, ZoneId zone) {
            var active = active(now, zone);
            return own.getOrDefault(active, own.getOrDefault(Profile.day, Limits.USUAL));
        }

        private Profile active(Instant now, ZoneId zone) {
            if (chosen != null && chosen.profile() != null) {
                var until = Instant.ofEpochMilli((long) (chosen.until() * 1000));
                if (now.isBefore(until) && !until.isAfter(now.plus(LONGEST))) return chosen.profile();
            }
            var local = now.atZone(zone);
            var minute = local.getHour() * 60 + local.getMinute();
            var weekend = local.getDayOfWeek() == DayOfWeek.SATURDAY || local.getDayOfWeek() == DayOfWeek.SUNDAY;
            for (var profile : List.of(Profile.sleep, Profile.school)) {
                if (timed.containsKey(profile) && timed.get(profile).contains(minute) && !(profile == Profile.school && weekend)) return profile;
            }
            return Profile.day;
        }
    }

    /** Her türün yeniden gelebileceği an, 1970'ten beri milisaniye. */
    static boolean allows(Map<Kind, Long> quietUntil, Kind kind, Instant now) {
        return quietUntil.entrySet().stream().noneMatch(e -> e.getKey().covers(kind) && now.toEpochMilli() < e.getValue());
    }

    static Map<Kind, Long> raised(Map<Kind, Long> quietUntil, Kind kind, Instant now) {
        var next = new EnumMap<Kind, Long>(Kind.class);
        next.putAll(quietUntil);
        next.put(kind, now.plus(kind.again).toEpochMilli());
        return next;
    }

    private static final int VERY_LOW = 54;
    private static final int LOOK_AHEAD = 20;
    private static final double SLOWEST_FALL = -0.5;
    /** Bunun altındayken hızlı yükselme uyarı değildir: düşük için verilen şeker etkisini gösteriyordur. */
    private static final int RISING_FROM = 140;
    private static final Duration HIGH_GAP = Duration.ofMinutes(16);
    private static final double COMING_DOWN = -1;

    /** Şu an uyarı gerektiren durum. `readings` eskiden yeniyedir; güncel olmayan ölçümle uyarı verilmez. */
    static Optional<GlucoseAlert> of(List<LiveReading> readings, Limits limits, ZoneId zone, Instant now) {
        if (readings.isEmpty()) return Optional.empty();
        var last = readings.getLast();
        if (!last.time().plus(LiveReading.STALE).isAfter(now) || last.time().isAfter(now.plus(LiveReading.STALE))) return Optional.empty();
        var clock = DateTimeFormatter.ofPattern("HH:mm").withZone(zone).format(last.time());
        var at = tr("Ölçüm {0}", clock);
        var value = last.mgdl() < 40 ? tr("DÜŞÜK (40 altı)") : last.mgdl() > 400 ? tr("YÜKSEK (400 üstü)") : last.mgdl() + " mg/dL";
        if (last.mgdl() < VERY_LOW) {
            return found(Kind.veryLow, tr("Çok düşük: {0}", value), tr("{0}. Hemen hızlı şeker verin, 15 dakika sonra yeniden ölçün.", at));
        }
        if (last.mgdl() < limits.low()) {
            return found(Kind.low, tr("Şeker düşük: {0}", value), tr("{0}. Düşük şeker adımlarını uygulayın, 15 dakika sonra yeniden ölçün.", at));
        }
        var slope = slope(readings);
        var minutes = highMinutes(readings, limits.high());
        // Ölçümler beş dakikada birdir; süre dolmasına bir ölçümden az kaldıysa dolmuş sayılır.
        if (minutes >= 0 && minutes >= limits.highMinutes() - 4 && (slope == null || slope > COMING_DOWN)) {
            return limits.highMinutes() == 0
                    ? found(Kind.high, tr("Şeker yüksek: {0}", value), tr("Ölçüm {0}. Seçtiğiniz {1} sınırının üstünde. Yemekten sonra yükselmesi beklenir; etkisi süren insülini kontrol edin.", clock, limits.high()))
                    : found(Kind.high, tr("Şeker uzun süredir yüksek: {0}", value), tr("Ölçüm {0}. En az {1} dakikadır {2} üstünde. Seti ve etkisi süren insülini kontrol edin, keton ölçün.", clock, minutes, limits.high()));
        }
        if (slope == null || last.time().plusSeconds(600).isBefore(now) || last.time().isAfter(now.plusSeconds(60))) return Optional.empty();
        if (slope <= SLOWEST_FALL && last.mgdl() + slope * LOOK_AHEAD < limits.low()) {
            return found(Kind.falling, tr("Şeker düşüyor: {0}", value), tr("{0}. 20 dakika içinde {1} altına inebilir; hızlı şekeri hazırlayın.", at, limits.low()));
        }
        if (limits.fast() == 0) return Optional.empty();
        var speed = Math.round(Math.abs(slope));
        if (slope <= -limits.fast()) {
            return found(Kind.dropping, tr("Şeker hızlı düşüyor: {0}", value),
                    tr("{0}. Dakikada yaklaşık {1} mg/dL düşüyor. Etkisi süren insülini kontrol edin, hızlı şeker yanınızda olsun.", at, speed));
        }
        if (slope >= limits.fast() && last.mgdl() >= RISING_FROM) {
            return found(Kind.rising, tr("Şeker hızlı yükseliyor: {0}", value),
                    tr("{0}. Dakikada yaklaşık {1} mg/dL yükseliyor. Yemek yendiyse insülinin verilip verilmediğine, yenmediyse sete bakın. Etkisi süren insülini hesaba katmadan ek doz vermeyin.", at, speed));
        }
        return Optional.empty();
    }

    private static Optional<GlucoseAlert> found(Kind kind, String title, String text) {
        return Optional.of(new GlucoseAlert(kind, title, text));
    }

    /** Son 20 dakikanın eğimi, mg/dL/dakika; en az üç ölçüm ve 9 dakika gerekir. */
    private static Double slope(List<LiveReading> readings) {
        var from = readings.getLast().time().minusSeconds(20 * 60);
        var recent = readings.stream().filter(r -> r.time().isAfter(from) && r.mgdl() >= 40 && r.mgdl() <= 400).toList();
        if (recent.size() < 3) return null;
        var minutes = Duration.between(recent.getFirst().time(), recent.getLast().time()).toMillis() / 60_000.0;
        return minutes < 9 ? null : (recent.getLast().mgdl() - recent.getFirst().mgdl()) / minutes;
    }

    /** Son ölçüme kadar kesintisiz yüksek geçen süre; son ölçüm yüksek değilse veya uyarı kapalıysa -1. */
    private static long highMinutes(List<LiveReading> readings, int high) {
        if (high == 0 || readings.getLast().mgdl() <= high) return -1;
        var first = readings.getLast().time();
        for (var r : readings.reversed()) {
            if (r.mgdl() <= high || Duration.between(r.time(), first).compareTo(HIGH_GAP) > 0) break;
            first = r.time();
        }
        return Duration.between(first, readings.getLast().time()).toMinutes();
    }
}
