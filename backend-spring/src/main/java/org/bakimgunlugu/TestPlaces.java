package org.bakimgunlugu;

import java.util.stream.Stream;

/** Örnek kipin uydurma yerleri. Adları ve numaraları gerçek bir kuruma ait olamaz. */
final class TestPlaces implements Places {
    @Override
    public Found near(Kind kind, Spot spot) {
        var places = kind == Kind.hospital
                ? Stream.of(place(spot, "Örnek Hastane A", "+90 000 000 00 01", null, null, 0.008), place(spot, "Örnek Hastane B", "+90 000 000 00 02", true, "24/7", 0.02),
                        place(spot, "Örnek Göz Hastanesi", null, false, null, 0.004))
                : Stream.of(place(spot, "Örnek Eczane A", "+90 000 000 00 03", null, "Mo-Sa 09:00-19:00", 0.003), place(spot, "Örnek Eczane B", null, null, null, 0.006));
        return new Found("TR", places.sorted(NEAREST).toList());
    }

    private static Place place(Spot spot, String name, String phone, Boolean emergency, String hours, double north) {
        double latitude = Math.round((spot.latitude() + north) * 1000) / 1000.0;
        return new Place(name, phone, "Örnek Sokak", emergency, hours, null, latitude, spot.longitude(), spot.metresTo(latitude, spot.longitude()));
    }
}
