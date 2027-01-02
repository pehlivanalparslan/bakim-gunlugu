package org.bakimgunlugu;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.bakimgunlugu.Model.Event;

/** Pompanın ne verdiğinin bilinmediği aralıklar. Kaydın gelmemiş olması insülin verilmediği anlamına gelmez. */
final class PumpGaps {
    private PumpGaps() {}

    record Gap(Instant from, Instant until) {
        boolean touches(Instant start, Instant end) {
            return from.isBefore(end) && until.isAfter(start);
        }
    }

    /** Pompa günde en az bir kayıt bırakır; bundan uzun sessizlik okunmamış sayılır. */
    private static final Duration SILENT = Duration.ofDays(1);

    /**
     * Son pompa kaydından sonrası da bilinmez. Uzun etkili insülin yazıldıysa kaleme geçilmiştir; o andan sonra pompa kaydı beklenmez.
     *
     * @param readAt kaynakların kayıt gelmese de okunduğu bilinen anlar
     */
    static List<Gap> of(List<Event> events, List<Instant> readAt, Instant now) {
        var insulin = events.stream().filter(e -> "insulin".equals(e.type())).toList();
        var known = Stream.concat(insulin.stream().filter(e -> List.of("pump", "loop").contains(e.source().kind())).map(PumpGaps::at), readAt.stream())
                .filter(t -> !t.isAfter(now)).sorted().toList();
        var pens = insulin.stream().filter(e -> CareRules.LONG_ACTING.equals(e.delivery())).map(PumpGaps::at).sorted().toList();
        var gaps = new ArrayList<Gap>();
        for (var i = 0; i < known.size(); i++) {
            var from = known.get(i);
            var last = i == known.size() - 1;
            var next = last ? now : known.get(i + 1);
            if (!last && Duration.between(from, next).compareTo(SILENT) <= 0 || !next.isAfter(from)) continue;
            gaps.add(new Gap(from, pens.stream().filter(p -> p.isAfter(from) && p.isBefore(next)).findFirst().orElse(next)));
        }
        return gaps;
    }

    private static Instant at(Event e) {
        return CareRules.instant(e.effectiveAt());
    }
}
