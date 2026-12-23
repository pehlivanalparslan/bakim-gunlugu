package org.bakimgunlugu;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.summingDouble;
import static java.util.stream.Collectors.toList;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.bakimgunlugu.Model.Event;
import org.bakimgunlugu.Report.Span;

/**
 * Rapordaki öneriler. Tekrarlayan bir örüntüyü, saatini ve hangi ayarın hangi yönde gözden geçirileceğini söyler; yeni
 * ayar değeri veya doz üretmez. Düşükler her zaman yükseklerden önce gelir: ADA Standards of Care 2026 eşikleri ve
 * HealthPartners CGM rehberindeki sıra kullanılır.
 */
final class Advice {
    private Advice() {}

    /** kind: LOW, HIGH, VARIATION, GOAL, DATA. Liste önem sırasındadır. finding ölçüleni, action yapılacak işi yazar. */
    record Item(String kind, String title, String finding, String action) {}

    private enum Slot {
        NIGHT("Gece", "00.00–06.00"), MORNING("Sabah", "06.00–12.00"), AFTERNOON("Öğleden sonra", "12.00–18.00"), EVENING("Akşam", "18.00–24.00");

        final String title;
        final String hours;

        Slot(String title, String hours) {
            this.title = title;
            this.hours = hours;
        }

        static Slot of(Span s) {
            return values()[s.hour() / 6];
        }
    }

    /** Bir günün o dilimi, en az yarısı ölçüldüyse örüntüye katılır; örüntü için en az 5 gün gerekir. */
    private static final double SLOT_MINUTES = 180;
    private static final int PATTERN_DAYS = 5;
    /** Düşük olayı, en az 15 dakika süren değerdir (uluslararası CGM uzlaşısı). */
    private static final double LOW_EVENT = 15;
    private static final double HIGH_EVENT = 60;
    private static final int VERY_LOW = 54;
    /** Hedefin dışında kalan paydan düşüklere ayrılan bölüm; genel hedefte yükseklere %25 kalır. */
    private static final int LOW_SHARE = 5;
    private static final double LOW_LIMIT = 4, VERY_LOW_LIMIT = 1, VARIATION_LIMIT = 36;
    /** Gecenin sonu başından bu kadar yüksekse yükselme gece olmuştur. */
    private static final double NIGHT_RISE = 30;
    private static final Duration AFTER_MEAL = Duration.ofHours(3);

    static List<Item> of(List<Span> spans, List<Event> events, Target target, double coverage) {
        var result = new ArrayList<Item>();
        if (spans.isEmpty()) {
            return List.of(new Item("DATA", "Önce ölçüm gerekli", "Bu dönemde kayıtlı sensör ölçümü yok.",
                    "Telefonda canlı şeker kaynağını ve kişisel günlüğü bağlayıp \"Verileri kişisel günlüğe kaydet\"i açın."));
        }
        var automatic = events.stream().anyMatch(e -> "microbolus".equals(e.delivery()) || "loop".equals(e.source().kind()));
        var low = Math.min(70, target.lowMgDl());
        var slots = new TreeMap<Slot, List<List<Span>>>();
        spans.stream().collect(groupingBy(Slot::of, TreeMap::new, groupingBy(Span::day, TreeMap::new, toList())))
                .forEach((slot, days) -> slots.put(slot, days.values().stream().filter(d -> Report.minutes(d) >= SLOT_MINUTES).toList()));

        var highs = new ArrayList<Item>();
        slots.forEach((slot, days) -> {
            if (days.size() < PATTERN_DAYS) return;
            var lowDays = days.stream().filter(d -> minutesBelow(d, low) >= LOW_EVENT).count();
            var veryLowDays = days.stream().filter(d -> minutesBelow(d, VERY_LOW) >= LOW_EVENT).count();
            if (veryLowDays >= 2 || lowDays >= 2 && lowDays * 5 >= days.size()) {
                result.add(lows(slot, days, lowDays, veryLowDays, low, automatic));
                return;
            }
            var all = days.stream().flatMap(List::stream).toList();
            var above = Report.percent(all, v -> v > target.highMgDl());
            var highDays = days.stream().filter(d -> minutesAbove(d, target.highMgDl()) >= HIGH_EVENT).count();
            if (above > Math.max(0, 100 - target.goalPercent() - LOW_SHARE) && highDays * 2 >= days.size()) {
                highs.add(highs(slot, days, above, highDays, target, events, spans, automatic));
            }
        });

        // Dilimlere yayılan düşükler tek tek örüntü oluşturmasa da toplamda sınırı aşabilir.
        double below = Report.percent(spans, v -> v < low), veryLow = Report.percent(spans, v -> v < VERY_LOW);
        if (result.isEmpty() && coverage >= Report.ENOUGH_COVERAGE && (below >= LOW_LIMIT || veryLow >= VERY_LOW_LIMIT)) {
            result.add(new Item("LOW", "Düşükler sınırın üstünde",
                    "%d mg/dL altında geçen süre %%%s, %d altında geçen süre %%%s; önerilen üst sınırlar %%4 ve %%1. Belirli bir saate toplanmıyor."
                            .formatted(low, number(below), VERY_LOW, number(veryLow)),
                    "Önce düşükleri azaltın. Her düşüğün öncesindeki doza, öğüne ve egzersize günlükten bakın; üst üste verilen düzeltmeler varsa aktif insülini hesaba katın."));
        }
        var anyLow = !result.isEmpty();
        for (var item : highs) {
            result.add(anyLow ? new Item(item.kind(), item.title(), item.finding(), "Önce yukarıdaki düşükleri çözün. " + item.action()) : item);
        }
        var variation = variation(spans);
        if (coverage >= Report.ENOUGH_COVERAGE && variation > VARIATION_LIMIT) {
            result.add(new Item("VARIATION", "Şeker çok dalgalanıyor",
                    "Değişkenlik %%%s; önerilen üst sınır %%36.".formatted(number(variation)),
                    "Düşüğü fazla karbonhidratla tedavi etmek ve yükseğe üst üste düzeltme yapmak dalgalanmayı büyütür. Düşükte ölçülü karbonhidrat alıp 15 dakika sonra yeniden bakın; düzeltmeden önce aktif insülini kontrol edin."));
        }
        if (coverage < Report.ENOUGH_COVERAGE) {
            result.add(new Item("DATA", "Veri eksik, sonuç yanıltabilir",
                    "Ölçülen süre %%%s; güvenilir bir sonuç için en az %%70 gerekir.".formatted(number(coverage)),
                    "Eksik günleri azaltmak için telefonda uygulamayı ev ağındayken günde en az iki kez açın. Kaynaklar yalnız son 12–24 saati verir."));
        } else {
            result.add(goal(spans, target, anyLow || below >= LOW_LIMIT, !highs.isEmpty()));
        }
        return result;
    }

    private static Item lows(Slot slot, List<List<Span>> days, long lowDays, long veryLowDays, int low, boolean automatic) {
        var finding = "%s arası, ölçülen %d günden %d tanesinde en az 15 dakika %d mg/dL altında geçti".formatted(slot.hours, days.size(), lowDays, low)
                + (veryLowDays > 0 ? "; bunlardan %d günde %d altı görüldü.".formatted(veryLowDays, VERY_LOW) : ".");
        var action = slot == Slot.NIGHT
                ? "Bazal bu saatlere fazla geliyor olabilir: düşüşün başladığı saatten birkaç saat öncesini de kapsayacak şekilde bazalı azaltma yönünde gözden geçirin. Bu gecelerden önce geç bir düzeltme dozu veya akşam egzersizi varsa önce onu değiştirin."
                : "Bu saatlerden önceki öğün dozu fazla geliyor olabilir: karbonhidrat oranını daha az insülin verecek yönde gözden geçirin (1 üniteye düşen gram artar). Düzeltme verirken aktif insülini düşün ve egzersiz günlerini ayrı değerlendirin.";
        return new Item("LOW", slot.title + " düşükleri: önce bunu çözün", finding, action + automatic(slot, automatic));
    }

    private static Item highs(Slot slot, List<List<Span>> days, double above, long highDays, Target target, List<Event> events, List<Span> spans, boolean automatic) {
        var finding = new StringBuilder("%s arasında %d mg/dL üstünde geçen süre %%%s; ölçülen %d günden %d tanesinde en az bir saat sürdü."
                .formatted(slot.hours, target.highMgDl(), number(above), days.size(), highDays));
        String action;
        if (slot == Slot.NIGHT) {
            // Yükselme gece mi oluyor, yoksa gece zaten yüksek mi başlıyor: ikisinin çözümü farklıdır.
            var rises = days.stream().filter(d -> d.getFirst().hour() == 0 && d.getLast().hour() == 5)
                    .map(d -> average(d.stream().filter(s -> s.hour() == 5).toList()) - average(d.stream().filter(s -> s.hour() == 0).toList())).sorted().toList();
            var rise = rises.isEmpty() ? 0 : rises.get(rises.size() / 2);
            if (rise >= NIGHT_RISE) {
                finding.append(" Şeker gece boyunca tipik olarak %d mg/dL yükseliyor.".formatted(Math.round(rise)));
                action = "Bazal bu saatlere az geliyor olabilir: yükselmenin başladığı saatten bir iki saat öncesinden başlayarak bazalı artırma yönünde gözden geçirin. Geç ve yağlı akşam yemeklerinin olduğu geceleri ayrı tutun.";
            } else {
                finding.append(" Gece çoğunlukla zaten yüksek başlıyor.");
                action = "Bazalı değiştirmeden önce akşam öğününe bakın: karbonhidrat sayımını, dozun zamanını ve akşam karbonhidrat oranını düzeltin; gece çoğu zaman kendiliğinden iner.";
            }
        } else {
            action = "Sırayla deneyin: (1) bu öğünlerin karbonhidratını tartarak sayın, (2) şeker düşük veya düşmekte değilken öğün dozunu yemekten yaklaşık 15 dakika önce verin, (3) sürüyorsa bu saatin karbonhidrat oranını daha çok insülin verecek yönde gözden geçirin (1 üniteye düşen gram azalır).";
            var meals = meals(slot, events, spans, target);
            if (meals[0] >= 3) finding.append(" Üst sınırın altında başlanan %d öğünden %d tanesinde sonraki 3 saatte sınır aşıldı.".formatted(meals[0], meals[1]));
            else action += " Bu saatlerdeki öğünleri günlüğe girerseniz rapor hangi öğünün yükselttiğini de sayar.";
        }
        return new Item("HIGH", slot.title + " yüksekleri", finding.toString(), action + automatic(slot, automatic));
    }

    private static String automatic(Slot slot, boolean automatic) {
        if (!automatic) return "";
        return slot == Slot.NIGHT ? " Otomatik sistem bazalı kendisi değiştirdiği için önce sistemin hedefine ve bazal profiline bakın."
                : " Otomatik sistem de insülin verdiği için oranı değiştirmeden önce o saatlerde ne verdiğini günlükten görün.";
    }

    /** Aralıkta başlayan öğün sayısı ve bunların kaçında sonraki 3 saatte üst sınırın aşıldığı. */
    private static int[] meals(Slot slot, List<Event> events, List<Span> spans, Target target) {
        int counted = 0, high = 0;
        for (var e : events) {
            if (!"meal".equals(e.type())) continue;
            var at = CareRules.instant(e.effectiveAt());
            if (at.atOffset(CareRules.TURKEY).getHour() / 6 != slot.ordinal()) continue;
            var before = spans.stream().filter(s -> within(s, at.minus(Duration.ofMinutes(15)), at)).reduce((a, b) -> b);
            var after = spans.stream().filter(s -> within(s, at, at.plus(AFTER_MEAL))).toList();
            // Başlangıcı bilinmeyen veya sonrası yarıdan az ölçülen öğün sayılmaz.
            if (before.isEmpty() || before.get().mgDl() > target.highMgDl() || Report.minutes(after) < AFTER_MEAL.toMinutes() / 2.0) continue;
            counted++;
            if (after.stream().anyMatch(s -> s.mgDl() > target.highMgDl())) high++;
        }
        return new int[] {counted, high};
    }

    private static boolean within(Span s, Instant from, Instant to) {
        return !s.at().isBefore(from) && !s.at().isAfter(to);
    }

    private static Item goal(List<Span> spans, Target target, boolean lows, boolean highs) {
        double inRange = Report.percent(spans, v -> v >= target.lowMgDl() && v <= target.highMgDl());
        var reached = "Aralıkta geçen süre %%%s (%d–%d mg/dL); hedef en az %%%d.".formatted(number(inRange), target.lowMgDl(), target.highMgDl(), target.goalPercent());
        if (inRange >= target.goalPercent()) {
            return lows ? new Item("GOAL", "Aralık hedefi tamam, düşükler sürüyor", reached, "Hedefi korurken düşükleri azaltmaya odaklanın.")
                    : highs ? new Item("GOAL", "Hedefe ulaşıldı", reached, "Daha da iyileştirmek isterseniz yukarıdaki saatlerden başlayın.")
                    : new Item("GOAL", "Hedefe ulaşıldı", reached, "Bu düzen işe yarıyor; ayarları değiştirmeden sürdürün.");
        }
        var worst = spans.stream().filter(s -> s.mgDl() < target.lowMgDl() || s.mgDl() > target.highMgDl())
                .collect(groupingBy(Slot::of, TreeMap::new, summingDouble(Span::minutes)))
                .entrySet().stream().max(Comparator.comparingDouble(Map.Entry::getValue)).orElseThrow().getKey();
        var missing = Math.round((target.goalPercent() - inRange) / 100 * 1440);
        return new Item("GOAL", "Hedefe günde %s kaldı".formatted(duration(missing)), reached,
                "Aralık dışı sürenin en büyük bölümü %s arasında. En çok kazandıracak değişiklik bu saatlerde.".formatted(worst.hours));
    }

    private static double minutesBelow(List<Span> spans, int limit) {
        return Report.minutes(spans.stream().filter(s -> s.mgDl() < limit).toList());
    }

    private static double minutesAbove(List<Span> spans, int limit) {
        return Report.minutes(spans.stream().filter(s -> s.mgDl() > limit).toList());
    }

    private static double average(List<Span> spans) {
        return spans.stream().mapToDouble(s -> s.mgDl() * s.minutes()).sum() / Report.minutes(spans);
    }

    private static double variation(List<Span> spans) {
        var mean = average(spans);
        return 100 * Math.sqrt(spans.stream().mapToDouble(s -> (s.mgDl() - mean) * (s.mgDl() - mean) * s.minutes()).sum() / Report.minutes(spans)) / mean;
    }

    private static String duration(long minutes) {
        return minutes < 60 ? minutes + " dakika" : minutes % 60 == 0 ? minutes / 60 + " saat" : minutes / 60 + " saat " + minutes % 60 + " dakika";
    }

    private static String number(double value) {
        var rounded = Report.round(value);
        return rounded == Math.rint(rounded) ? String.valueOf((long) rounded) : String.valueOf(rounded).replace('.', ',');
    }
}
