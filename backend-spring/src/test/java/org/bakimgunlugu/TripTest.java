package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.stream.Stream;
import org.bakimgunlugu.CareModel.CareRecord;
import org.bakimgunlugu.CareModel.CareView;
import org.bakimgunlugu.CareModel.Trip;
import org.bakimgunlugu.CareModel.TripGuide;
import org.bakimgunlugu.CareModel.TripPlan;
import org.bakimgunlugu.CareModel.TripStep;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.web.server.ResponseStatusException;

/** Seyahat hazırlığı: eksik adet, günlere göre adımlar, saat farkı ve kaynaklı kurallar. */
class TripTest {
    private static final String NOW = "2026-12-23T14:00:00+03:00";
    private static final TripPlan HOME = new TripPlan(null, null, false, null);
    private static final TripPlan BERLIN = new TripPlan("DE", null, true, 40);

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {"9,-", "8,İnfüzyon seti 1 adet", "2,İnfüzyon seti 6 adet"})
    void missingSuppliesLeaveOutWhatIsUsedBeforeLeaving(int count, String missing) {
        // Değişim günleri 23, 26 ve 29 Aralık; 1-7 Ocak için iki kat 6 adet.
        var text = step(trip(HOME, change("2026-12-20"), supply(count, null)), "stock").text();
        assertEquals(missing != null, text.contains("Eksikleri tamamlayın"), text);
        if (missing != null) assertTrue(text.contains(missing), text);
    }

    @Test
    void boxExpiringDuringTheTripIsMissing() {
        assertTrue(step(trip(HOME, change("2026-12-20"), supply(20, "2027-01-03")), "stock").text().contains("İnfüzyon seti 6 adet"));
        assertTrue(step(trip(HOME), "stock").text().startsWith("Malzemeyi sayın"));
    }

    @Test
    void stepsFollowTheCalendarAndReachTodosAndReminders() {
        var view = view(record(BERLIN, List.of("askLetter")));
        var trip = view.trips().getFirst();
        assertEquals("Almanya", trip.countryName());
        assertEquals(LocalDate.parse("2026-11-20"), step(trip, "talk").on());
        assertEquals(LocalDate.parse("2026-12-18"), step(trip, "airline").on());
        assertEquals(trip.steps().stream().map(TripStep::on).sorted().toList(), trip.steps().stream().map(TripStep::on).toList());
        assertTrue(step(trip, "talk").due());
        assertFalse(step(trip, "askLetter").due());
        assertFalse(step(trip, "pack").due());
        assertTrue(view.todos().stream().anyMatch(t -> t.text().equals("Gezi: 5 hazırlık adımının günü geldi")), view.todos().toString());
        // Yalnız gelecekteki günler; varınca yapılacak saat ayarı bildirilmez.
        assertEquals(List.of("trip-t-2026-12-25", "trip-t-2026-12-31"), view.reminders().stream().map(CareModel.Reminder::id).filter(id -> id.startsWith("trip")).toList());
        // Yola çıkınca eski adımlar uyarı vermez.
        assertTrue(Care.view(List.of(record(BERLIN, null)), null, HealthFile.Notices.NONE, CareRules.instant("2027-01-02T10:00:00+03:00")).todos().isEmpty());
        assertTrue(Trips.CODES.containsAll(Stream.concat(trip.steps().stream().map(TripStep::code), trip.items().stream().map(CareModel.TripItem::code)).toList()));
    }

    @Test
    void homeTripHasNoFlightOrClockAdvice() {
        var trip = trip(HOME);
        assertTrue(trip.steps().stream().noneMatch(s -> List.of("airline", "insurance", "sold", "clockThere", "clockBack").contains(s.code())));
        assertTrue(trip.items().stream().noneMatch(i -> List.of("cabin", "clock").contains(i.code())));
        assertEquals(List.of("Yolda", "İnsülini koruma", "Gittiğiniz yerde"), trip.guides().stream().map(TripGuide::title).toList());
        // Eski kayıtta plan yoktur: uçuş ve saat farkı bilinmez, ikisi de anlatılır.
        assertTrue(trip(null).guides().stream().map(TripGuide::title).toList().containsAll(List.of("Havalimanında", "Saat farkı")));
    }

    @ParameterizedTest
    @CsvSource({"DE,-,2027-01-01,2027-01-07,Orada saat Türkiye'den 2 saat geri.", "JP,-,2027-01-01,2027-01-07,Orada saat Türkiye'den 6 saat ileri.",
            "IR,-,2027-01-01,2027-01-07,Orada saat Türkiye'den 30 dakika ileri.", "IN,-,2027-01-01,2027-01-07,Orada saat Türkiye'den 2 saat 30 dakika ileri.",
            "US,America/New_York,2027-01-01,2027-01-07,Orada saat Türkiye'den 8 saat geri.",
            "DE,-,2027-03-26,2027-03-30,'Gidiş günü orada saat Türkiye''den 2 saat geri, dönüş günü Türkiye''den 1 saat geri: bu arada orada saat değişiyor.'"})
    void clockDifferenceFollowsTheDates(String country, String zone, String from, String to, String line) {
        var plan = new TripPlan(country, zone.equals("-") ? null : zone, true, null);
        assertEquals(line, clockLines(plan, from, to).getFirst());
    }

    @Test
    void unknownZoneIsNotGuessed() {
        var plan = new TripPlan("US", null, true, null);
        assertTrue(clockLines(plan, "2027-01-01", "2027-01-07").getFirst().startsWith("Bu ülkede birden çok saat dilimi var"));
        // Saati aynı olan ülkede saat bölümü yoktur.
        assertTrue(Trips.view(List.of(record(new TripPlan("SA", null, true, null), null)), List.of(), LocalDate.parse("2026-12-23")).getFirst().guides().stream().noneMatch(g -> g.title().equals("Saat farkı")));
    }

    @Test
    void insulinIsCountedOnlyFromWhatThePersonWrote() {
        assertTrue(insulin(trip(BERLIN)).startsWith("İnsülin: 7 gün × 40 ünite × 2 = 560 ünite, 300 ünitelik kalem veya kartuştan en az 2 adet."));
        assertEquals("İnsülin: gerekeceğini düşündüğünüzün iki katı", insulin(trip(HOME)));
    }

    /** Her kuralın adresi vardır; ünite yalnız çanta listesinde ve eczane satırında geçer. */
    @Test
    void everyGuideNamesItsSourceAndGivesNoDose() {
        for (var plan : new TripPlan[] {null, HOME, BERLIN, new TripPlan("US", null, true, null)}) {
            for (var guide : trip(plan).guides()) {
                assertFalse(guide.sources().isEmpty());
                assertTrue(guide.sources().stream().allMatch(s -> s.url().startsWith("https://")));
                assertTrue(guide.lines().stream().noneMatch(l -> l.matches(".*\\d+ ünite.*|.*%.*")), guide.toString());
            }
        }
    }

    @Test
    void everyZoneExistsAndEveryCountryHasATurkishName() {
        TravelZones.all().forEach((country, zones) -> {
            assertFalse(zones.isEmpty());
            zones.forEach(z -> assertDoesNotThrow(() -> ZoneId.of(z)));
            assertNotEquals(country, TravelZones.name(country));
        });
        var names = TravelZones.countries().stream().map(TravelZones.Country::name).toList();
        assertTrue(names.indexOf("Cezayir") < names.indexOf("Çad") && names.indexOf("Çin") < names.indexOf("Danimarka"), names.toString());
        assertFalse(names.contains("Türkiye"));
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {"TR,-,40", "XX,-,40", "-,Europe/Berlin,40", "DE,Asia/Tokyo,40", "DE,-,0", "DE,-,301"})
    void invalidPlanIsRefused(String country, String zone, Integer units) {
        assertThrows(ResponseStatusException.class, () -> input("trip", new TripPlan(country, zone, true, units)).check(CareRules.instant(NOW)));
    }

    @Test
    void onlyATripHasAPlan() {
        assertDoesNotThrow(() -> input("trip", BERLIN).check(CareRules.instant(NOW)));
        assertThrows(ResponseStatusException.class, () -> input("medicine", BERLIN).check(CareRules.instant(NOW)));
    }

    private static CareInput input(String kind, TripPlan plan) {
        var trip = kind.equals("trip");
        return new CareInput(kind, OffsetDateTime.parse(NOW), null, null, null, null, null, "Gezi", null, null, null, null, null, null, null, null, null,
                trip ? LocalDate.parse("2027-01-01") : null, trip ? LocalDate.parse("2027-01-07") : null, null, null, plan);
    }

    private static List<String> clockLines(TripPlan plan, String from, String to) {
        var record = record(plan, null, from, to);
        return Trips.view(List.of(record), List.of(), LocalDate.parse("2026-12-23")).getFirst().guides().stream().filter(g -> g.title().equals("Saat farkı")).findFirst().orElseThrow().lines();
    }

    private static String insulin(Trip trip) {
        return trip.items().stream().filter(i -> i.code().equals("insulin")).findFirst().orElseThrow().text();
    }

    private static TripStep step(Trip trip, String code) {
        return trip.steps().stream().filter(s -> s.code().equals(code)).findFirst().orElseThrow();
    }

    private static Trip trip(TripPlan plan, CareRecord... others) {
        return view(Stream.concat(Stream.of(record(plan, null)), Stream.of(others)).toArray(CareRecord[]::new)).trips().getFirst();
    }

    private static CareView view(CareRecord... records) {
        return Care.view(List.of(records), null, HealthFile.Notices.NONE, CareRules.instant(NOW));
    }

    private static CareRecord record(TripPlan plan, List<String> done) {
        return record(plan, done, "2027-01-01", "2027-01-07");
    }

    private static CareRecord record(TripPlan plan, List<String> done, String from, String to) {
        return new CareRecord("t", "trip", "2026-12-20T10:00:00+03:00", null, null, null, null, null, "Gezi", null, null, null, null, null, null, null, null, null, null,
                LocalDate.parse(from), LocalDate.parse(to), done, null, plan);
    }

    private static CareRecord change(String day) {
        return new CareRecord("c", "change", day + "T10:00:00+03:00", "set", 3, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    private static CareRecord supply(int count, String expires) {
        return new CareRecord("s", "supply", "2026-12-21T10:00:00+03:00", "set", null, null, null, null, "Set", null, null, null, null, count,
                expires == null ? null : LocalDate.parse(expires), null, "home", null, null, null, null, null, null, null);
    }
}
