package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import org.bakimgunlugu.Model.Event;
import org.bakimgunlugu.Model.Gap;
import org.bakimgunlugu.Model.Source;
import org.bakimgunlugu.PumpEvents.Batch;
import org.bakimgunlugu.PumpEvents.Item;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;

/** Pompa ve Loop kayıtlarının aktarılması: yenileme, düzeltme, silme ve belirsiz miktar. */
class PumpEventsTest {
    private static final Source LOOP = new Source("loop", "Nightscout");
    private static final Instant NOW = CareRules.instant("2026-12-23T14:00:00+03:00");
    private static final LocalDate TODAY = LocalDate.parse("2026-12-23");

    @TempDir
    Path folder;
    private PumpEvents store;

    private static PumpEvents open(Path folder) throws Exception {
        return TestStore.open(folder).pumpEvents();
    }

    @BeforeEach
    void open() throws Exception {
        store = open(folder);
    }

    private static OffsetDateTime at(String time) {
        return OffsetDateTime.parse(time.length() == 5 ? "2026-12-23T" + time + ":00+03:00" : time);
    }

    private static Item bolus(String id, String time, Double requested, Double delivered) {
        return new Item(id, "bolus", at(time), null, requested, delivered, null);
    }

    private static Item basal(String id, String time, String end, Double rate) {
        return new Item(id, "basal", at(time), at(end), null, null, rate);
    }

    private boolean send(Instant now, String from, String to, Item... events) {
        var batch = new Batch(LOOP, at(from), at(to), List.of(events));
        batch.check(now);
        return store.replace(batch, now);
    }

    private Event only() {
        assertEquals(1, store.all().size());
        return store.all().getFirst();
    }

    @Test
    void replacesOnlyTheGivenRange() throws Exception {
        send(NOW, "08:00", "14:00", bolus("a", "09:00", null, 1.0), bolus("b", "12:00", null, 2.0), bolus("c", "13:00", null, 3.0));
        // Kaynakta b düzeltildi, c silindi; a aralığın dışında kaldı.
        assertTrue(send(NOW, "10:00", "14:00", bolus("b", "12:00", null, 1.5)));
        assertFalse(send(NOW.plusSeconds(300), "10:00", "14:00", bolus("b", "12:00", null, 1.5)), "Değişmeyen kayıt yeniden yazılmamalı");
        for (var events : List.of(store.all(), open(folder).all())) {
            assertEquals(List.of("a", "b"), events.stream().map(Event::sourceEventId).toList());
            assertEquals(List.of(1.0, 1.5), events.stream().map(Event::deliveredUnits).toList());
        }
        assertTrue(send(NOW, "08:00", "14:00"));
        assertEquals(0, open(folder).all().size());
    }

    @Test
    void coversSeveralDaysAndKeepsOtherSources() {
        send(NOW, "2026-12-22T14:00:00+03:00", "14:00", bolus("dün", "2026-12-22T23:59:00+03:00", null, 1.0), bolus("bugün", "00:01", null, 2.0));
        var pump = new Batch(new Source("pump", "Pompa"), at("08:00"), at("14:00"), List.of());
        store.replace(pump, NOW);
        assertEquals(2, store.all().size());
        // Aynı kaydın saati öbür güne düzeltildi.
        send(NOW, "2026-12-22T14:00:00+03:00", "14:00", bolus("bugün", "2026-12-22T23:58:00+03:00", null, 2.0));
        assertEquals("2026-12-22T23:58:00+03:00", only().effectiveAt());
    }

    @Test
    void freshBolusStaysPendingUntilReadAgain() {
        send(NOW, "13:00", "14:00", bolus("a", "13:50", null, 5.0));
        assertEquals("started", only().status());
        assertEquals(5.0, only().requestedUnits());
        assertNull(only().deliveredUnits());
        // Bolus yarıda kesildi; kaynak miktarı düzeltti.
        send(NOW.plusSeconds(600), "13:00", "14:00", bolus("a", "13:50", 5.0, 1.8));
        assertEquals("partial", only().status());
        assertEquals(1.8, only().deliveredUnits());
    }

    @Test
    void unknownAmountAndRateAreNotCounted() {
        send(NOW, "08:00", "14:00", bolus("a", "09:00", 3.0, null), basal("t", "10:00", "10:30", 1.25));
        var events = CareRules.reconcile(store.all());
        var summary = CareRules.summarize(events, TODAY, NOW);
        assertNull(summary.total());
        // Bolus tek tek bildirilir; yalnız hızı bilinen bazal ise bazal boşluğudur.
        assertEquals(List.of(new Gap("UNKNOWN_AMOUNT", 1), new Gap("BASAL_HOLE", null)), summary.gaps());
        assertEquals(1.25, events.getLast().rateUnitsPerHour());
    }

    @Test
    void sameDoseTypedByHandIsNotCountedTwice() {
        send(NOW, "08:00", "14:00", bolus("a", "09:00", null, 2.0));
        var events = new ArrayList<>(store.all());
        var manual = new Event("insulin", "elle", "elle", new Source("manual", "Elle giriş"), "2026-12-23T09:01:00+03:00", "2026-12-23T09:02:00+03:00",
                "verified", "U", null, null, null, "bolus", "completed", null, 2.0, null, null, null, null, null, null, null, null, null, null, true);
        events.add(manual);
        var result = CareRules.reconcile(events);
        assertEquals(2.0, CareRules.summarize(result, TODAY, NOW).total());
        assertEquals(store.all().getFirst().id(), result.getLast().possibleDuplicateOf());
    }

    @Test
    void rejectsBadBatch() {
        for (var bad : List.of(
                new Batch(new Source("manual", "Elle"), at("08:00"), at("14:00"), List.of()),
                new Batch(LOOP, at("14:00"), at("08:00"), List.of()),
                new Batch(LOOP, at("08:00"), at("15:00"), List.of()),
                new Batch(LOOP, at("08:00"), at("14:00"), null),
                new Batch(LOOP, at("08:00"), at("14:00"), List.of(bolus("a", "07:59", null, 1.0))),
                new Batch(LOOP, at("08:00"), at("14:00"), List.of(bolus("a", "09:00", null, 1.0), bolus("a", "10:00", null, 1.0))),
                new Batch(LOOP, at("08:00"), at("14:00"), List.of(bolus("a", "09:00", null, -1.0))),
                new Batch(LOOP, at("08:00"), at("14:00"), List.of(basal("a", "09:00", "08:59", 1.0))))) {
            assertThrows(ResponseStatusException.class, () -> bad.check(NOW), bad.toString());
        }
    }

    /** Üç ay boyunca beş dakikada bir kayıt; her aktarımda bütün liste yeniden tekilleştirilir. */
    @Test
    void staysFastWithMonthsOfEvents() {
        var events = new ArrayList<Event>();
        for (var i = 0; i < 90 * 288; i++) {
            var time = CareRules.iso(NOW.minusSeconds(300L * i));
            for (var kind : List.of("loop", "manual")) {
                events.add(new Event("insulin", kind + i, kind + i, new Source(kind, kind), time, time, "verified", "U", null, null, null, "bolus",
                        "completed", null, 0.1, null, null, null, null, null, null, null, null, null, null, null));
            }
        }
        // Olağan süre 1 saniye; GitHub'ın Mac'leri bazen 20 kat yavaş. Her dozu her dozla karşılaştırmak dakikalar sürerdi.
        var result = assertTimeout(Duration.ofSeconds(30), () -> CareRules.reconcile(events));
        assertEquals(90 * 288, result.stream().filter(e -> e.possibleDuplicateOf() != null).count());
    }

    @Test
    void lateSourceIsReported() throws Exception {
        assertEquals(List.of(), store.late(NOW));
        // Kayıt gelmese de okunan an saklanır ve sunucu yeniden açılınca kaybolmaz.
        assertTrue(send(NOW, "08:00", "14:00"));
        assertFalse(send(NOW, "08:00", "14:00"));
        assertEquals(List.of(), store.late(NOW.plus(Duration.ofMinutes(15))));
        for (var s : List.of(store, open(folder))) {
            var late = s.late(NOW.plus(Duration.ofMinutes(16)));
            assertEquals(1, late.size());
            assertTrue(late.getFirst().startsWith("Nightscout kayıtları 23.12 14:00"), late.getFirst());
        }
        // Eski günün sonradan tamamlanması son okuma anını geri almaz.
        send(NOW, "2026-12-22T08:00:00+03:00", "2026-12-22T09:00:00+03:00");
        assertEquals(List.of(), store.late(NOW));
        // Bırakılan pompa hesabı sonsuza kadar durdurmaz.
        assertEquals(List.of(), store.late(NOW.plus(Duration.ofDays(3))));
    }
}
