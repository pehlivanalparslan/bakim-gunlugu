package org.bakimgunlugu;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.io.IOException;
import java.util.Comparator;
import java.util.List;

/** Yakındaki hastane veya eczaneleri bulan kaynak. Kişinin adı, günlüğü ve sağlık verisi buraya hiç verilmez. */
interface Places {
    enum Kind { hospital, pharmacy }

    /** Yaklaşık 100 metreye yuvarlanmış konum; saklanmaz ve günlüğe yazılmaz. */
    record Spot(double latitude, double longitude) {
        static Spot rounded(double latitude, double longitude) {
            return new Spot(Math.round(latitude * 1000) / 1000.0, Math.round(longitude * 1000) / 1000.0);
        }

        /** Kuş uçuşu metre. */
        int metresTo(double toLatitude, double toLongitude) {
            var a = Math.toRadians(latitude);
            var b = Math.toRadians(toLatitude);
            var h = Math.pow(Math.sin((b - a) / 2), 2) + Math.cos(a) * Math.cos(b) * Math.pow(Math.sin(Math.toRadians(toLongitude - longitude) / 2), 2);
            return (int) Math.round(2 * 6_371_000 * Math.asin(Math.min(1, Math.sqrt(h))));
        }

        @Override
        public String toString() {
            return "Spot";
        }
    }

    /**
     * Kaynağın yazmadığı alan null kalır, tahmin edilmez.
     *
     * @param emergency kaynakta acil servisi var veya yok yazıyorsa
     * @param hours kaynağın çalışma saati yazısı, olduğu gibi
     * @param dutyUntil nöbetçi listesinden gelen eczanede nöbetin bitişi
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Place(String name, String phone, String address, Boolean emergency, String hours, String dutyUntil, double latitude, double longitude, int distanceM) {}

    /** @param country konumun ülkesi (ISO 3166-1); kaynak söylemiyorsa null */
    record Found(String country, List<Place> places) {}

    int SHOWN = 10;
    /** Acil servisi olmadığı yazan hastane sona kalır. */
    Comparator<Place> NEAREST = Comparator.<Place, Boolean>comparing(p -> Boolean.FALSE.equals(p.emergency())).thenComparing(Place::distanceM);

    Found near(Kind kind, Spot spot) throws IOException, InterruptedException;
}
