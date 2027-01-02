package org.bakimgunlugu;

import static org.bakimgunlugu.DoseEstimateTest.NOW;
import static org.bakimgunlugu.DoseEstimateTest.at;
import static org.bakimgunlugu.DoseEstimateTest.care;
import static org.bakimgunlugu.DoseEstimateTest.longActing;
import static org.bakimgunlugu.DoseEstimateTest.settings;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import org.bakimgunlugu.DoseEstimateTest.Child;
import org.bakimgunlugu.Sensitivity.Group;
import org.bakimgunlugu.Sensitivity.Link;
import org.junit.jupiter.api.Test;

/** Duyarlılığı bilinen sentetik kayıtlarda saat, dönem ve bakım kayıtlarına göre değişimin bulunması. */
class SensitivityTest {
    private static Sensitivity of(Child child, DoseSettings settings, boolean showCare) {
        return Sensitivity.of(NOW, child.readings, child.events, settings, child.care, showCare, child.unrecorded, child.pumpGaps);
    }

    private static Sensitivity of(Child child) {
        return of(child, null, true);
    }

    /** Gece 1 ünite yaklaşık `factor` mg/dL düşürür; günden güne biraz oynar. */
    private static void corrections(Child child, int fromDay, int toDay, double factor) {
        for (var day = fromDay; day <= toDay; day++) child.correction(day, "23:00", 2, 250, factor + day % 3 - 1);
    }

    private static Link link(Sensitivity s, String title) {
        return s.links().stream().filter(l -> l.title().equals(title)).findFirst().orElseThrow();
    }

    private static void around(double expected, Group group) {
        assertNotNull(group.lowMgDl(), group.toString());
        assertTrue(group.lowMgDl() <= expected + 1 && group.highMgDl() >= expected - 1, group.toString());
    }

    private static void exercise(Child child, int daysAgo, String time) {
        child.care.add(care("{\"id\":\"e%d\",\"kind\":\"exercise\",\"at\":\"%s\",\"minutes\":45}".formatted(daysAgo, CareRules.iso(at(daysAgo, time)))));
    }

    @Test
    void showsARangeForTheHourAndComparesItWithTheSetting() {
        var child = new Child();
        corrections(child, 1, 8, 40);
        var night = of(child, settings(8, 60), true).hours().getLast();
        assertEquals("17:00–24:00", night.title());
        assertEquals(8, night.records());
        around(40, night);
        assertTrue(night.text().contains("(60) bu aralığın üstünde"), night.text());
        assertTrue(of(child, settings(8, 30), true).hours().getLast().text().contains("altında"));
        assertTrue(of(child, settings(8, 40), true).hours().getLast().text().contains("bu aralıkta"));
        assertFalse(of(child).hours().getLast().text().contains("İDF"), "Ayar girilmediyse karşılaştırılmaz");
        var morning = of(child).hours().get(1);
        assertNull(morning.lowMgDl());
        assertEquals(0, morning.records());
    }

    @Test
    void fewRecordsGiveNoRange() {
        var child = new Child();
        corrections(child, 1, 4, 40);
        var result = of(child);
        assertEquals(4, result.records());
        for (var g : result.hours()) assertNull(g.lowMgDl());
        for (var g : result.periods()) assertNull(g.lowMgDl());
        assertTrue(result.links().stream().allMatch(l -> l.text().contains("karşılaştırılmadı")));
    }

    @Test
    void findsTheChangeBetweenWeeks() {
        var child = new Child();
        corrections(child, 1, 13, 40);
        corrections(child, 30, 45, 60);
        var result = of(child);
        assertEquals(12, result.periods().size());
        assertEquals("17 Aralık–23 Aralık", result.periods().getFirst().title());
        around(40, result.periods().getFirst());
        around(60, result.periods().get(5));
        assertNull(result.periods().get(2).lowMgDl());
        assertTrue(link(result, "Son haftalar").text().contains("daha az düşürmüş"), link(result, "Son haftalar").text());
    }

    /** Haftada bir iki uygun düzeltmesi olan kişide hafta yerine dört hafta gösterilir. */
    @Test
    void fallsBackToLongerPeriods() {
        var child = new Child();
        for (var day = 1; day <= 56; day += 4) child.correction(day, "23:00", 2, 250, 40 + day % 3);
        var periods = of(child).periods();
        assertEquals(3, periods.size());
        around(41, periods.getFirst());
        around(41, periods.get(1));
    }

    @Test
    void exerciseInTheDayBeforeIsComparedAndNotCalledACause() {
        var child = new Child();
        corrections(child, 1, 6, 60);
        corrections(child, 10, 16, 40);
        for (var day = 1; day <= 6; day++) exercise(child, day, "16:00");
        var link = link(of(child), "Egzersiz");
        assertEquals(List.of(6, 7), link.groups().stream().map(Group::records).toList());
        assertTrue(link.text().contains("daha çok düşürmüş") && link.text().contains("Nedeni bu olmayabilir"), link.text());
        // Ölçüm saatlerine veya hemen öncesine denk gelen egzersiz düzeltmeyi bütünüyle eler.
        exercise(child, 10, "21:30");
        assertEquals(6, link(of(child), "Egzersiz").groups().getLast().records());
    }

    @Test
    void smallDifferenceIsNotReported() {
        var child = new Child();
        corrections(child, 1, 6, 41);
        corrections(child, 10, 16, 40);
        for (var day = 1; day <= 6; day++) exercise(child, day, "16:00");
        assertEquals("İki grup arasında belirgin fark görülmedi.", link(of(child), "Egzersiz").text());
    }

    /** Hastalık günleri öteki gruplara karışmaz, yalnız kendi karşılaştırmasında görünür. */
    @Test
    void illnessDaysStandApart() {
        var child = new Child();
        corrections(child, 1, 6, 25);
        corrections(child, 10, 16, 40);
        for (var day = 1; day <= 6; day++) {
            child.care.add(care("{\"id\":\"k%d\",\"kind\":\"ketone\",\"at\":\"%s\",\"ketoneMmolL\":0.9,\"vomiting\":false}".formatted(day, CareRules.iso(at(day, "20:00")))));
        }
        var result = of(child);
        assertEquals(7, result.records());
        around(40, result.hours().getLast());
        var link = link(result, "Hastalık");
        assertEquals(6, link.groups().getFirst().records());
        assertTrue(link.text().contains("daha az düşürmüş"), link.text());
        assertTrue(result.skipped().isEmpty(), "Karşılaştırmada kullanılan kayıt atlandı diye yazılmaz");
    }

    @Test
    void comparesSetAgeOnlyWhenItIsKnown() {
        var child = new Child();
        corrections(child, 1, 18, 40);
        for (var day = 1; day <= 12; day += 3) {
            child.care.add(care("{\"id\":\"s%d\",\"kind\":\"change\",\"item\":\"set\",\"lastsDays\":3,\"at\":\"%s\"}".formatted(day, CareRules.iso(at(day + 2, "12:00")))));
        }
        var groups = link(of(child), "İnfüzyon seti").groups();
        assertEquals(4, groups.getFirst().records());
        assertEquals(8, groups.getLast().records());
    }

    /** Düşükle biten düzeltme ölçülemez; atılıp geriye kalanlardan aralık çıkarmak duyarlılığı düşük gösterirdi. */
    @Test
    void lowsHideTheRangeInsteadOfBiasingIt() {
        var child = new Child();
        corrections(child, 1, 8, 40);
        for (var day = 9; day <= 11; day++) child.correction(day, "23:00", 5, 250, 50);
        var night = of(child).hours().getLast();
        assertNull(night.lowMgDl());
        assertEquals(3, night.lows());
        assertTrue(night.text().contains("daha güçlü"), night.text());
    }

    @Test
    void automaticSystemAndMissingPumpRecordsGiveNothing() {
        var child = new Child();
        corrections(child, 1, 8, 40);
        var automatic = new DoseSettings(settings(8, 40).periods(), 110, new BigDecimal(6), new BigDecimal("0.1"), BigDecimal.TEN, true);
        assertNotNull(of(child, automatic, true).blocked());
        assertTrue(of(child, automatic, true).hours().isEmpty());
        child.pumpGaps.add(new PumpGaps.Gap(at(20, "00:00"), NOW));
        assertEquals(0, of(child).records());
        assertEquals(8, of(child).skipped().getFirst().count());
    }

    @Test
    void careRecordsStayHiddenWithoutPermission() {
        var child = new Child();
        corrections(child, 1, 8, 40);
        exercise(child, 1, "22:30");
        var result = of(child, null, false);
        assertEquals(List.of("Son haftalar"), result.links().stream().map(Link::title).toList());
        assertEquals(List.of("Diğer nedenler"), result.skipped().stream().map(DoseEstimate.Skipped::text).toList());
    }

    @Test
    void pumpSilenceIsUnknownUntilPensStart() {
        var child = new Child();
        corrections(child, 1, 3, 40);
        corrections(child, 10, 12, 40);
        var gaps = PumpGaps.of(child.events, List.of(), NOW);
        assertEquals(List.of(new PumpGaps.Gap(at(10, "23:00"), at(3, "23:00")), new PumpGaps.Gap(at(1, "23:00"), NOW)), gaps);
        assertEquals(1, PumpGaps.of(child.events, List.of(NOW), NOW).size(), "Şimdiye kadar okunan kaynakta son boşluk yoktur");
        child.events.add(longActing(at(9, "22:00")));
        assertEquals(at(9, "22:00"), PumpGaps.of(child.events, List.of(NOW), NOW).getFirst().until());
        assertTrue(PumpGaps.of(List.of(longActing(at(9, "22:00"))), List.of(), NOW).isEmpty(), "Pompası olmayanda boşluk aranmaz");
    }
}
