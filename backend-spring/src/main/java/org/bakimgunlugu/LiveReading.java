package org.bakimgunlugu;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/** Sensör ölçümü. `trend` hesaplanamadıysa null'dır. */
record LiveReading(Instant time, int mgdl, String trend) {
    static final Duration STALE = Duration.ofMinutes(15);

    /** Dexcom ve Nightscout aynı yön adlarını kullanır. */
    private static final Map<String, String> TRENDS = Map.of("DoubleUp", "doubleUp", "SingleUp", "up", "FortyFiveUp", "slightUp",
            "Flat", "flat", "FortyFiveDown", "slightDown", "SingleDown", "down", "DoubleDown", "doubleDown");

    static String trend(String name) {
        return name == null ? null : TRENDS.get(name);
    }

    /** iPhone'daki canlı etkinliğin içeriği. Swift'teki LiveState ile aynıdır; ikisi contract/live-state.json ile sınanır. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record State(long time, int mgdl, String trend, List<Dot> dots) {
        record Dot(long ago, int mgdl) {}

        private static final int HISTORY_MINUTES = 180;
        /** Apple bildirimi 4 KB ile sınırlar. */
        private static final int MAX_DOTS = 60;

        /** `readings` eskiden yeniyedir ve boş olamaz. */
        static State of(List<LiveReading> readings) {
            var last = readings.getLast();
            var recent = readings.subList(0, readings.size() - 1).stream()
                    .map(r -> new Dot(Math.round(Duration.between(r.time, last.time).toMillis() / 60_000.0), r.mgdl))
                    .filter(d -> d.ago >= 0 && d.ago <= HISTORY_MINUTES).toList();
            var step = recent.size() / MAX_DOTS + 1;
            var dots = IntStream.range(0, recent.size()).filter(i -> (recent.size() - 1 - i) % step == 0).mapToObj(recent::get).toList();
            return new State(last.time.getEpochSecond(), last.mgdl, last.trend, dots);
        }
    }
}
