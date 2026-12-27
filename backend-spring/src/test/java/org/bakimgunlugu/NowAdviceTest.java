package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.bakimgunlugu.Glucose.Reading;
import org.bakimgunlugu.Model.Event;
import org.bakimgunlugu.Model.Source;
import org.bakimgunlugu.NowAdvice.Question;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.web.server.ResponseStatusException;

/** Doz rakamının ne zaman ve nasıl hesaplandığı. Değerler yalnız sınama içindir. */
class NowAdviceTest {
    private static final Instant NOW = CareRules.instant("2026-12-23T13:00:00+03:00");
    /** 10 g/ünite, 50 mg/dL/ünite, hedef 100, 5 saat, 0,1 adım, en çok 15. */
    private static final DoseSettings SETTINGS = settings("0.1", false);

    private static DoseSettings settings(String step, boolean automatic) {
        return new DoseSettings(List.of(new DoseSettings.Period("00:00", new BigDecimal(20), new BigDecimal(100)),
                new DoseSettings.Period("11:00", new BigDecimal(10), new BigDecimal(50))), 100, new BigDecimal(5), new BigDecimal(step), new BigDecimal(15), automatic);
    }

    /** Son 20 dakikada verilen eğimle bu değere gelen sensör. */
    private static List<Reading> sensor(int value, double perMinute) {
        var result = new ArrayList<Reading>();
        for (var minute = 17; minute >= 2; minute -= 5) {
            result.add(new Reading(NOW.minus(Duration.ofMinutes(minute)), (int) Math.round(value - perMinute * (minute - 2)), "Sensör"));
        }
        return result;
    }

    private static Event insulin(int minutesAgo, String status, Double delivered, String delivery, String kind, String duplicateOf) {
        var at = CareRules.iso(NOW.minus(Duration.ofMinutes(minutesAgo)));
        return new Event("insulin", "i" + minutesAgo, "i" + minutesAgo, new Source(kind, kind), at, at, "verified", "U", null, null, null, delivery, status,
                3.0, delivered, null, null, null, null, null, null, null, duplicateOf, null, null, null);
    }

    private static Event bolus(int minutesAgo, double units) {
        return insulin(minutesAgo, "completed", units, "bolus", "manual", null);
    }

    private static Event other(String type, int minutesAgo, Integer value) {
        var at = CareRules.iso(NOW.minus(Duration.ofMinutes(minutesAgo)));
        return new Event(type, type + minutesAgo, type, new Source("manual", "Elle giriş"), at, at, "verified", null, value, "Yemek", 50.0, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, true);
    }

    private static NowAdvice ask(List<Reading> readings, Integer carbs, Event... events) {
        return NowAdvice.of(NOW, readings, List.of(events), SETTINGS, null, new Question(carbs == null ? null : new BigDecimal(carbs), true, null));
    }

    /** 20 ünitelik uzun etkili doz, hızlı etkili sayılsaydı düzeltmeyi bütünüyle silerdi. */
    @Test
    void longActingInsulinIsNotActiveInsulin() {
        var glucose = List.of(new Reading(NOW.minus(Duration.ofMinutes(2)), 200, "Sensör"));
        var advice = ask(glucose, null, insulin(60, "completed", 20.0, "longActing", "manual", null));
        assertEquals(0, advice.activeUnits());
        assertTrue(advice.activeDoses().isEmpty());
        assertEquals(ask(glucose, null).dose().units(), advice.dose().units());
    }

    private static void refused(NowAdvice advice, String reason) {
        assertNull(advice.dose(), "Rakam verilmemeliydi");
        assertTrue(advice.noDose().stream().anyMatch(r -> r.contains(reason)), advice.noDose().toString());
    }

    @ParameterizedTest
    @CsvSource({
        "100, 60, 6",      // yalnız öğün
        "200, , 2",        // yalnız düzeltme: (200-100)/50
        "200, 60, 8",
        "150, 60, 7",      // öğünle birlikte aralıktaki değer de hedefe çekilir
        "150, , 0",        // aralıkta, öğün yok: insülin yok
        "180, , 0",
        "80, 60, 5.6",     // hedefin altında: öğünden düşülür
        "75, 3, 0",        // eksi doz olmaz
        "100, 57, 5.7",
        "100, 58, 5.8",
    })
    void calculates(int glucose, Integer carbs, double expected) {
        assertEquals(expected, ask(sensor(glucose, 0), carbs).dose().units());
    }

    @Test
    void roundsDownToStep() {
        for (var c : new String[][] {{"0.5", "5.5"}, {"1", "5"}, {"0.05", "5.9"}, {"0.1", "5.9"}}) {
            var advice = NowAdvice.of(NOW, sensor(100, 0), List.of(), settings(c[0], false), null, new Question(new BigDecimal(59), true, null));
            assertEquals(Double.parseDouble(c[1]), advice.dose().units(), c[0]);
        }
    }

    @Test
    void usesPeriodOfNow() {
        var evening = CareRules.instant("2026-12-23T10:59:00+03:00");
        var reading = List.of(new Reading(evening, 100, "Sensör"));
        assertEquals(3, NowAdvice.of(evening, reading, List.of(), SETTINGS, null, new Question(new BigDecimal(60), true, null)).dose().units());
        var start = CareRules.instant("2026-12-23T11:00:00+03:00");
        assertEquals(6, NowAdvice.of(start, List.of(new Reading(start, 100, "Sensör")), List.of(), SETTINGS, null, new Question(new BigDecimal(60), true, null)).dose().units());
    }

    @Test
    void insulinCurveFallsFromOneToZero() {
        var action = Duration.ofHours(5);
        assertEquals(1, NowAdvice.remaining(Duration.ZERO, action), 1e-9);
        assertEquals(0, NowAdvice.remaining(action, action), 1e-9);
        assertTrue(NowAdvice.remaining(action.minusSeconds(1), action) < 0.001, "Eğri sonda sıfıra iner");
        var previous = 1.0;
        for (var hours = 4; hours <= 8; hours++) {
            previous = 1.0;
            for (var minute = 5; minute <= hours * 60; minute += 5) {
                var left = NowAdvice.remaining(Duration.ofMinutes(minute), Duration.ofHours(hours));
                assertTrue(left <= previous && left >= 0);
                previous = left;
            }
        }
        // En hızlı azalma 75. dakikadadır.
        double before = slope(60, action), peak = slope(75, action), after = slope(90, action);
        assertTrue(peak > before && peak > after);
        // Etki süresi uzadıkça daha çok insülin kalmış sayılır.
        assertTrue(NowAdvice.remaining(Duration.ofHours(3), Duration.ofHours(6)) > NowAdvice.remaining(Duration.ofHours(3), Duration.ofHours(4)));
    }

    private static double slope(int minute, Duration action) {
        return NowAdvice.remaining(Duration.ofMinutes(minute).minusSeconds(30), action) - NowAdvice.remaining(Duration.ofMinutes(minute).plusSeconds(30), action);
    }

    @Test
    void subtractsActiveInsulin() {
        // Az önce verilen 2 ünite, 2 ünitelik düzeltmeyi karşılar.
        var advice = ask(sensor(200, 0), null, bolus(0, 2));
        assertEquals(0, advice.dose().units());
        assertEquals(2, advice.activeUnits());
        // Aralıkta ama etkisi süren insülin düşürecekse önceden söylenir; öğün yendiyse söylenmez.
        assertTrue(ask(sensor(120, 0), null, bolus(0, 2)).action().contains("70'in altına indirebilir"));
        assertFalse(ask(sensor(120, 0), null, bolus(0, 2), other("meal", 30, null)).action().contains("indirebilir"));
        assertFalse(ask(sensor(120, 0), null, bolus(0, 0.9)).action().contains("indirebilir"));
        // Etki süresi dolmuş doz sayılmaz.
        assertEquals(2, ask(sensor(200, 0), null, bolus(300, 9)).dose().units());
        assertEquals(0, ask(sensor(200, 0), null, bolus(300, 9)).activeUnits());
    }

    @Test
    void activeInsulinWithoutRecentMealAlsoReducesNewMeal() {
        assertEquals(3, ask(sensor(100, 0), 60, bolus(0, 3)).dose().units());
        // Önceki öğün için verilmiş insülin yeni öğünden düşülmez ama uyarısı yazılır.
        var after = ask(sensor(100, 0), 60, bolus(0, 3), other("meal", 60, null));
        assertEquals(6, after.dose().units());
        assertTrue(after.notes().stream().anyMatch(n -> n.contains("O öğün yenmediyse")));
        // Şimdi yenecek öğün günlüğe önceden yazıldıysa önceki öğün sayılmaz.
        assertEquals(3, ask(sensor(100, 0), 60, bolus(0, 3), other("meal", 0, null)).dose().units());
        // Şeker hedefin altındaysa önceki öğün olsa da düşülür.
        assertEquals(2.6, ask(sensor(80, 0), 60, bolus(0, 3), other("meal", 60, null)).dose().units());
    }

    @Test
    void neverGivesFigureWhenLowOrGoingLow() {
        var low = ask(sensor(69, 0), 60);
        refused(low, "düşük");
        assertEquals("LOW", low.level());
        assertTrue(low.action().contains("15 g") && low.action().contains("15 dakika sonra"));
        var veryLow = ask(sensor(53, 0), 60);
        assertEquals("VERY_LOW", veryLow.level());
        assertTrue(veryLow.action().contains("112"));
        assertNotNull(ask(sensor(70, 0), 60).dose());
        refused(ask(sensor(110, -1.5), 60), "düşmeye gidiyor");
        refused(ask(sensor(250, -2.2), 60), "hızlı düşüyor");
        // Yavaş düşerken öğün hesaplanır, düzeltme eklenmez.
        var falling = ask(sensor(200, -1.2), 60);
        assertEquals(6, falling.dose().units());
        assertEquals(0, falling.dose().correctionUnits());
        // Düşerken etkisi süren insülin, önceki öğün olsa da yeni öğünden düşülür.
        assertEquals(3, ask(sensor(200, -1.2), 60, bolus(0, 3), other("meal", 60, null)).dose().units());
        // Düşükten yeni çıkıldıysa beklenir.
        refused(ask(sensor(90, 0), 60, other("fingerstick", 14, 65)), "15 dakikada");
        assertNotNull(ask(sensor(90, 0), 60, other("fingerstick", 16, 65)).dose());
    }

    @Test
    void neverGivesFigureWithoutFreshGlucose() {
        refused(ask(List.of(), 60), "ölçümü yok");
        refused(ask(List.of(new Reading(NOW.minus(Duration.ofMinutes(11)), 150, "Sensör")), 60), "ölçümü yok");
        // Gelecekteki ölçüm kullanılmaz.
        refused(ask(List.of(new Reading(NOW.plusSeconds(60), 150, "Sensör")), 60), "ölçümü yok");
        // Yeni parmak ucu ölçümü yeter; yönü bilinmediği yazılır.
        var finger = ask(List.of(), 60, other("fingerstick", 3, 100));
        assertEquals(6, finger.dose().units());
        assertTrue(finger.notes().stream().anyMatch(n -> n.contains("yönü bilinmiyor")));
        // Sensörden sonra ölçülen parmak ucu geçerlidir.
        refused(ask(sensor(150, 0), 60, other("fingerstick", 1, 62)), "düşük");
        refused(ask(List.of(new Reading(NOW, 401, "Sensör")), null), "400");
    }

    @Test
    void neverGivesFigureWhenInsulinIsUncertain() {
        refused(ask(sensor(200, 0), 60, insulin(10, "started", null, "bolus", "pump", null)), "teyit bekleyen");
        refused(ask(sensor(200, 0), 60, insulin(10, "completed", null, "bolus", "pump", null)), "miktarı bilinmeyen");
        refused(ask(sensor(200, 0), 60, insulin(10, "cancelled", 1.0, "bolus", "pump", null)), "miktarı bilinmeyen");
        refused(ask(sensor(200, 0), 60, insulin(10, "completed", 2.0, "bolus", "manual", "x")), "olası kopya");
        assertNull(ask(sensor(200, 0), 60, insulin(10, "started", null, "bolus", "pump", null)).activeUnits(), "Bilinmeyen insülin sıfır görünmemeli");
        // Etkisi bitmiş belirsizlik, uygulanmamış öneri ve hiç verilmemiş iptal engel değildir.
        assertEquals(8, ask(sensor(200, 0), 60, insulin(301, "started", null, "bolus", "pump", null), insulin(10, "recommended", null, "bolus", "pump", null),
                insulin(11, "cancelled", 0.0, "bolus", "pump", null)).dose().units());
        var unconfirmed = NowAdvice.of(NOW, sensor(200, 0), List.of(), SETTINGS, null, new Question(new BigDecimal(60), null, null));
        refused(unconfirmed, "onaylamadınız");
    }

    @Test
    void neverGivesFigureWithAutomaticSystem() {
        refused(NowAdvice.of(NOW, sensor(200, 0), List.of(), settings("0.1", true), null, new Question(new BigDecimal(60), true, null)), "sistem");
        refused(ask(sensor(200, 0), 60, insulin(30, "completed", 0.1, "microbolus", "pump", null)), "sistem");
        refused(ask(sensor(200, 0), 60, insulin(30, "completed", 1.0, "bolus", "loop", null)), "sistem");
        var low = ask(sensor(60, 0), null, insulin(30, "completed", 0.1, "microbolus", "pump", null));
        assertTrue(low.action().startsWith("5–10 g"), low.action());
    }

    @Test
    void neverGivesFigureWithoutSettingsOrAboveLimit() {
        refused(NowAdvice.of(NOW, sensor(200, 0), List.of(), null, null, new Question(new BigDecimal(60), true, null)), "ayarlarınız girilmemiş");
        assertEquals(15, ask(sensor(100, 0), 150).dose().units());
        refused(ask(sensor(100, 0), 152), "en yüksek dozu");
    }

    @Test
    void ketonesStopCalculation() {
        refused(NowAdvice.of(NOW, sensor(300, 0), List.of(), SETTINGS, null, new Question(null, true, "present")), "Keton var");
        var unknown = NowAdvice.of(NOW, sensor(300, 0), List.of(), SETTINGS, null, new Question(null, true, "unknown"));
        assertEquals(4, unknown.dose().units());
        assertTrue(unknown.notes().getFirst().contains("Keton"));
        var none = NowAdvice.of(NOW, sensor(300, 0), List.of(), SETTINGS, null, new Question(null, true, "none"));
        assertFalse(none.notes().stream().anyMatch(n -> n.contains("Keton")));
    }

    private static NowAdvice withKetone(int glucose, String value, boolean vomiting, int minutesAgo, String answer) {
        var measured = new CareModel.Ketone("k", CareRules.iso(NOW.minus(Duration.ofMinutes(minutesAgo))), new BigDecimal(value), minutesAgo >= 120,
                CareAdvice.ketone(new BigDecimal(value), vomiting));
        return NowAdvice.of(NOW, sensor(glucose, 0), List.of(), SETTINGS, measured, new Question(new BigDecimal(60), true, answer));
    }

    @Test
    void recordedKetoneStopsCalculation() {
        for (var value : List.of("0.6", "1.5", "3")) refused(withKetone(200, value, false, 30, null), "Bakım bölümündeki");
        refused(withKetone(200, "0.2", true, 30, null), "Bakım bölümündeki");
        assertNotNull(withKetone(200, "0.5", false, 30, null).dose());
        // Kişi "yok" dese de kayıtlı yüksek ölçüm, eskimiş olsa bile engeldir.
        var old = withKetone(300, "0.8", false, 130, "none");
        refused(old, "10:50, kandaki keton 0,8 mmol/L");
        assertTrue(old.action().contains("yeniden ölçüp kaydedin"));
        // Yeni normal ölçüm uyarıyı kaldırır, eskisi kaldırmaz.
        assertFalse(withKetone(300, "0.1", false, 30, null).notes().stream().anyMatch(n -> n.contains("Keton")));
        assertTrue(withKetone(300, "0.1", false, 121, null).notes().stream().anyMatch(n -> n.contains("Keton")));
        refused(withKetone(300, "0.1", false, 30, "present"), "Keton var");
    }

    /** Şeker aralıkta olsa da yapılacak bir adım varken "gerekmiyor" yazılmaz. */
    @Test
    void neverSaysNothingToDoWhenAStepIsDue() {
        var nothing = "bir şey yapmanız gerekmiyor";
        assertTrue(ask(sensor(140, 0), null).action().contains(nothing));
        assertTrue(withKetone(140, "0.1", false, 30, null).action().contains(nothing));
        for (var value : List.of("0.6", "0.8", "1.5", "3")) {
            for (var minutes : List.of(30, 130)) {
                var action = withKetone(140, value, false, minutes, null).action();
                assertFalse(action.contains(nothing), action);
                assertTrue(action.contains("kandaki keton") && action.contains("Bakım bölümündeki adımları izleyin"), action);
                assertEquals(action.strip(), action);
            }
        }
        assertFalse(withKetone(140, "0.2", true, 30, null).action().contains(nothing));
        var present = NowAdvice.of(NOW, sensor(140, 0), List.of(), SETTINGS, null, new Question(null, true, "present")).action();
        assertTrue(present.startsWith("Keton var.") && !present.contains(nothing), present);
        var recovered = ask(sensor(90, 0), null, other("fingerstick", 14, 65)).action();
        assertTrue(recovered.contains("15 dakika sonra yeniden ölçün") && !recovered.contains(nothing), recovered);
        var symptoms = NowAdvice.of(NOW, sensor(140, 0), List.of(), SETTINGS, null, new Question(null, true, null), List.of(), List.of(NOW.minus(Duration.ofMinutes(5)))).action();
        assertTrue(symptoms.contains("parmak ucundan ölçün") && !symptoms.contains(nothing), symptoms);
        var falling = ask(sensor(150, -2.5), null).action();
        assertTrue(falling.startsWith("Şeker hızlı düşüyor.") && !falling.contains(nothing), falling);
    }

    /** Başlık, yapılacak bir şey varken yalnız "aralıkta" demez; düşük şekerin başlığı ketondan önce gelir. */
    @Test
    void titleNamesWhatNeedsAction() {
        assertEquals("Şeker aralıkta", withKetone(140, "0.1", false, 30, null).title());
        assertEquals("Keton yükselmeye başlamış, şeker aralıkta", withKetone(140, "0.8", false, 30, null).title());
        assertEquals("Keton yüksek, şeker yüksek", withKetone(200, "1.5", false, 30, null).title());
        assertEquals("Keton yüksek, şeker çok yüksek", withKetone(300, "1.5", false, 30, null).title());
        assertEquals("Keton yüksek: acile gidin", withKetone(140, "3", false, 30, null).title());
        assertEquals("Keton yüksek: acile gidin", withKetone(140, "1.5", true, 30, null).title());
        assertEquals("Kusma var, şeker aralıkta", withKetone(140, "0.2", true, 30, null).title());
        assertEquals("Keton var, şeker çok yüksek", withKetone(300, "0.1", false, 30, "present").title());
        assertEquals("Düşük: şimdi karbonhidrat alın", withKetone(62, "1.5", false, 30, null).title());
        assertEquals("Şeker hızlı düşüyor", ask(sensor(150, -2.5), null).title());
        assertEquals("Şeker aralıkta, yeniden ölçün", ask(sensor(90, 0), null, other("fingerstick", 14, 65)).title());
    }

    @Test
    void showsStepsAndExpiry() {
        var dose = ask(sensor(200, 0), 60, bolus(0, 1)).dose();
        assertEquals(7, dose.units());
        assertEquals(List.of("Öğün: 60 g ÷ 10 = 6 ünite", "Düzeltme: (200 − 100) ÷ 50 = 2 ünite", "Etkisi süren insülin: 1 ünite, bunun 1 ünitesi düşüldü",
                "Sonuç: 7 ünite, 0,1 ünitelik adıma aşağı yuvarlandı: 7 ünite"), dose.steps());
        assertEquals("2026-12-23T13:08:00+03:00", dose.validUntil());
    }

    @Test
    void rejectsWrongSettings() {
        SETTINGS.check();
        var good = SETTINGS.periods();
        var bad = List.of(
                new DoseSettings(List.of(), 100, new BigDecimal(5), BigDecimal.ONE, BigDecimal.TEN, false),
                new DoseSettings(List.of(good.get(1)), 100, new BigDecimal(5), BigDecimal.ONE, BigDecimal.TEN, false),
                new DoseSettings(List.of(good.get(0), good.get(1), good.get(1)), 100, new BigDecimal(5), BigDecimal.ONE, BigDecimal.TEN, false),
                new DoseSettings(List.of(new DoseSettings.Period("00:00", BigDecimal.ZERO, BigDecimal.TEN)), 100, new BigDecimal(5), BigDecimal.ONE, BigDecimal.TEN, false),
                new DoseSettings(List.of(new DoseSettings.Period("00:00", BigDecimal.TEN, null)), 100, new BigDecimal(5), BigDecimal.ONE, BigDecimal.TEN, false),
                new DoseSettings(List.of(new DoseSettings.Period("25:00", BigDecimal.TEN, BigDecimal.TEN)), 100, new BigDecimal(5), BigDecimal.ONE, BigDecimal.TEN, false),
                new DoseSettings(good, 70, new BigDecimal(5), BigDecimal.ONE, BigDecimal.TEN, false),
                new DoseSettings(good, 100, new BigDecimal(3), BigDecimal.ONE, BigDecimal.TEN, false),
                new DoseSettings(good, 100, new BigDecimal(5), new BigDecimal("0.3"), BigDecimal.TEN, false),
                new DoseSettings(good, 100, new BigDecimal(5), BigDecimal.ONE, new BigDecimal(60), false),
                new DoseSettings(good, 100, new BigDecimal(5), BigDecimal.ONE, BigDecimal.TEN, null));
        for (var settings : bad) assertThrows(ResponseStatusException.class, settings::check, settings.toString());
        for (var question : List.of(new Question(new BigDecimal(-1), true, null), new Question(new BigDecimal(301), true, null),
                new Question(new BigDecimal("1.25"), true, null), new Question(null, true, "belki"))) {
            assertThrows(ResponseStatusException.class, question::check);
        }
    }

    private static Event meal(int minutesAgo, Double carbs) {
        var at = CareRules.iso(NOW.minus(Duration.ofMinutes(minutesAgo)));
        return new Event("meal", "meal" + minutesAgo, "meal" + minutesAgo, new Source("manual", "Elle giriş"), at, at, "verified", "g", null, "Meyve suyu", carbs, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, true);
    }

    /** 15 g meyve suyu en çok 1,5 ünitelik insülini karşılar; kalan düzeltme insülini yeni öğünden düşülmelidir. */
    @Test
    void smallMealDoesNotHideLargeActiveInsulin() {
        var units = ask(sensor(100, 0), 60, bolus(60, 4), meal(40, 15.0)).dose().units();
        var without = ask(sensor(100, 0), 60, bolus(60, 4)).dose().units();
        assertTrue(units < without + 1.5, units + " ünite; meyve suyu yazılmasaydı " + without);
        // Miktarı 0 veya bilinmeyen öğün hiçbir insülini karşılamış sayılmaz.
        assertEquals(without, ask(sensor(100, 0), 60, bolus(60, 4), meal(40, 0.0)).dose().units());
        assertEquals(without, ask(sensor(100, 0), 60, bolus(60, 4), meal(40, null)).dose().units());
        // Ayrılan pay ve nedeni gösterilir.
        assertTrue(ask(sensor(100, 0), 60, bolus(60, 4), meal(40, 15.0)).dose().steps().stream().anyMatch(t -> t.contains("önceki öğüne sayılan payı")));
        assertTrue(ask(sensor(100, 0), 60, bolus(60, 4), meal(40, null)).notes().stream().anyMatch(t -> t.contains("karbonhidratı yazılmamış")));
        // Yemek yenmeyecekse düşme uyarısı da kaybolmaz.
        assertTrue(ask(sensor(120, 0), null, bolus(60, 4), meal(40, 15.0)).action().contains("70'in altına indirebilir"));
    }

    /** Etkisi süren insülin düşülünce sonuç kişinin en yüksek dozuna sığabilir; eskiden 16 ünite çıktığı için rakam verilmezdi. */
    @Test
    void correctedFigureMayFitUnderMaximum() {
        var dose = ask(sensor(100, 0), 160, bolus(60, 4), meal(40, 15.0)).dose();
        assertTrue(dose.units() > 12 && dose.units() < 15, dose.toString());
        refused(ask(sensor(100, 0), 160), "en yüksek dozu");
    }

    /** Karışık durum: önceki öğünün insülini öğüne, sonraki düzeltme yeni hesaba sayılır. */
    @Test
    void correctionAfterMealIsNotHiddenByMeal() {
        var advice = ask(sensor(100, 0), 60, bolus(120, 6), meal(120, 60.0), bolus(20, 3));
        var correctionLeft = 3 * NowAdvice.remaining(Duration.ofMinutes(20), Duration.ofHours(5));
        assertEquals(6 - correctionLeft, advice.dose().units(), 0.1);
    }

    /** Öğünden çok önce verilen düzeltme, sonradan yenen bolussuz ara öğüne sayılmaz. */
    @Test
    void earlierCorrectionIsNotAssignedToLaterSnack() {
        assertEquals(ask(sensor(100, 0), 60, bolus(100, 4)).dose().units(), ask(sensor(100, 0), 60, bolus(100, 4), meal(40, 40.0)).dose().units());
    }

    /** 20 dakikanın iki ucu yakın olsa da son 10 dakikada hızla düşen şeker. */
    @Test
    void turnFromRiseToFastFallStopsCalculation() {
        var values = List.of(160, 205, 190, 165);
        var readings = new ArrayList<Reading>();
        for (var i = 0; i < 4; i++) readings.add(new Reading(NOW.minus(Duration.ofMinutes(17 - 5 * i)), values.get(i), "Sensör"));
        refused(ask(readings, 60), "hızlı düşüyor");
    }

    /** Telefonun saati ileriyse pompa dozu birkaç dakika sonrasının saatiyle gelebilir. */
    @Test
    void doseFromSlightlyFastClockIsNotIgnored() {
        refused(ask(sensor(200, 0), 60, insulin(-3, "started", null, "bolus", "pump", null)), "teyit bekleyen");
        assertEquals(5, ask(sensor(200, 0), 60, insulin(-3, "completed", 3.0, "bolus", "pump", null)).dose().units());
    }

    /** Ekrandaki rakam yalnız dayandığı kayıtlar değişince eskir; geçen süre özeti değiştirmez. */
    @Test
    void basisChangesOnlyWithTheRecords() {
        var basis = ask(sensor(200, 0), 60, bolus(60, 4), meal(100, 15.0)).basis();
        assertEquals(basis, ask(sensor(200, 0), 30, bolus(60, 4), meal(100, 15.0)).basis());
        var events = List.of(bolus(60, 4), meal(100, 15.0));
        var question = new Question(null, true, null);
        assertEquals(basis, NowAdvice.of(NOW.plusSeconds(90), sensor(200, 0), events, SETTINGS, null, question).basis());
        for (var other : List.of(ask(sensor(201, 0), 60, bolus(60, 4), meal(100, 15.0)), ask(sensor(200, 0), 60, bolus(60, 5), meal(100, 15.0)),
                ask(sensor(200, 0), 60, bolus(60, 4), meal(100, 25.0)), ask(sensor(200, 0), 60, bolus(60, 4)), ask(sensor(200, 0), 60, meal(100, 15.0)))) {
            assertNotEquals(basis, other.basis());
        }
    }
}
