package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.bakimgunlugu.CareModel.TripPlan;

/** Gidilen yerin saatinin Türkiye'den farkı, dakika. Artı: orası ileride. Bilinmiyorsa null. */
record TripClock(Integer atStart, Integer atEnd) {
    static TripClock of(LocalDate start, LocalDate end, TripPlan plan) {
        // Ülke yazılmayan planda gezi Türkiye içindedir; planı olmayan eski kayıtta bilinmez.
        if (plan.country() == null) return plan.flight() == null ? new TripClock(null, null) : new TripClock(0, 0);
        var zones = TravelZones.of(plan.country());
        var zone = plan.zone() != null ? plan.zone() : zones.size() == 1 ? zones.getFirst() : null;
        return zone == null ? new TripClock(null, null) : new TripClock(difference(start, zone), difference(end, zone));
    }

    boolean known() {
        return atStart != null;
    }

    boolean changes() {
        return known() && (atStart != 0 || atEnd != 0);
    }

    private static int difference(LocalDate day, String zone) {
        var noon = day.atTime(LocalTime.NOON).toInstant(ZoneOffset.UTC);
        return (ZoneId.of(zone).getRules().getOffset(noon).getTotalSeconds() - CareRules.TURKEY.getTotalSeconds()) / 60;
    }

    static String text(int minutes) {
        if (minutes == 0) return tr("Türkiye ile aynı");
        var size = Math.abs(minutes);
        var length = size % 60 == 0 ? tr("{0} saat", size / 60) : size < 60 ? tr("{0} dakika", size) : tr("{0} saat {1} dakika", size / 60, size % 60);
        return minutes > 0 ? tr("Türkiye'den {0} ileri", length) : tr("Türkiye'den {0} geri", length);
    }
}
