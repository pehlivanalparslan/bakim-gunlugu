package org.bakimgunlugu;

import java.util.stream.Stream;
import org.bakimgunlugu.Model.Event;

/** Kullanıcının "bunlar ayrı iki doz" onayı. */
public record SeparateDoses(Ref dose, Ref other) {
    /** Birleşen kayıtta görünen id değişebildiği için kaynağın kendi olay kimliği saklanır. */
    public record Ref(String source, String sourceEventId) {
        boolean isIn(Event e) {
            var merged = e.mergedFrom() == null ? Stream.<Ref>empty()
                    : e.mergedFrom().stream().map(m -> new Ref(m.source().name(), m.sourceEventId()));
            return Stream.concat(Stream.of(of(e)), merged).anyMatch(this::equals);
        }

        static Ref of(Event e) {
            return new Ref(e.source().name(), e.sourceEventId());
        }
    }

    static SeparateDoses of(Event dose, Event other) {
        return new SeparateDoses(Ref.of(dose), Ref.of(other));
    }

    /** Sonradan gelen bilgi hangi kaydın asıl sayıldığını değiştirebilir; sıra önemsizdir. */
    boolean covers(Event a, Event b) {
        return dose.isIn(a) && other.isIn(b) || dose.isIn(b) && other.isIn(a);
    }
}
