package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.bakimgunlugu.Model.Event;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/**
 * İsteğe bağlı yapay zeka yorumu. Uygulamanın kendi önerisi ve hesabı buna bağlı değildir: ayrı bir yanıtta gelir, gelmezse hiçbir şey eksilmez.
 * Düşük şeker gibi acil durumlarda sorulmaz. Doz rakamı buradan çıkmaz.
 */
@Component
@DiaryScoped
class Ai {
    private static final Duration READINGS = Duration.ofHours(3), MEALS = Duration.ofHours(4), KEEP = Duration.ofMinutes(10);
    private static final int NEXT_HOURS = 4;

    private record Kept(String key, Instant at, AiAnswer answer) {}

    private interface Work {
        AiAnswer run() throws Assistant.Unavailable;
    }

    private final Assistant assistant;
    private final Settings settings;
    private final JsonMapper json;
    private final Plans plans;
    private final Clock clock;
    private final int dailyLimit;
    /** Ekran aynı veriyle yeniden açılınca servise ikinci kez para ödenmez. Yalnız bellektedir. */
    private final Map<String, Kept> kept = new ConcurrentHashMap<>();
    private LocalDate day;
    private int asked;

    Ai(Assistant assistant, Settings settings, JsonMapper json, Plans plans, Clock clock, @Value("${ai.daily-limit}") int dailyLimit) {
        this.assistant = assistant;
        this.settings = settings;
        this.json = json;
        this.plans = plans;
        this.clock = clock;
        this.dailyLimit = dailyLimit;
    }

    AiAnswer.View view(Person person) {
        var consent = new ArrayList<>(List.of(
                tr("Açarsanız \"Şimdi ne yapmalı?\" ve \"Kayıtlardan K/İ ve İDF\" ekranları her açıldığında sağlık verileriniz ABD'deki Anthropic şirketinin Claude yapay zeka servisine gönderilir."),
                tr("Giden: şeker ölçümleri, insülin dozları, öğünlerin karbonhidratı, doz ayarlarınız ve son günlerin saatlik özeti."),
                tr("Gitmeyen: adınız, öğün ve kaynak adları, notlar, belgeler, bakım kayıtları ve tarihler. Kayıtların yalnız saati ve kaç gün önce olduğu gider."),
                tr("Anthropic gönderilen veriyi 30 gün saklar."),
                tr("Her yorum ücretlidir ve sunucudaki API hesabına yazılır; günde en çok {0} yorum istenir.", dailyLimit),
                tr("Yapay zeka yanılabilir. Doz rakamı vermez ve siz uygulamadıkça hiçbir ayarı değiştirmez. Kapatınca veya ulaşılamayınca ekranlar bugünkü gibi çalışır.")));
        if (assistant.kind() == Assistant.Kind.test) consent.addFirst(tr("Örnek kip: hiçbir şey gönderilmez, yorumlar uydurmadır. Gerçek servis bağlanınca şunlar geçerlidir:"));
        return new AiAnswer.View(assistant.kind(), on(), person.isOwner(), consent);
    }

    void choose(boolean on) {
        settings.saveAi(new AiAnswer.Saved(on, CareRules.iso(clock.instant().truncatedTo(ChronoUnit.SECONDS))));
        if (!on) kept.clear();
    }

    private boolean on() {
        return assistant.kind() != Assistant.Kind.none && settings.ai().map(AiAnswer.Saved::on).orElse(false);
    }

    /** hours: son 14 günün saatlik özeti; geçmişi görme izni olmayan kişi için boştur. again: kişi aynı veri için yeni yorum istedi. */
    AiAnswer now(NowAdvice advice, List<Glucose.Reading> readings, List<Event> events, DoseSettings dose, List<Report.Hour> hours, boolean again) {
        if (!on()) return off(advice.basis());
        if (advice.rulesOnly()) return AiAnswer.rules(tr("Bu durumda yapay zekaya sorulmaz; yalnız uygulamanın sabit güvenlik kuralları geçerlidir."), advice.basis());
        var now = CareRules.instant(advice.now());
        var glucose = advice.glucose();
        var hour = now.atOffset(CareRules.TURKEY).getHour();
        var data = new Assistant.NowData(CareRules.iso(now).substring(11, 16), glucose.mgDl(), glucose.changePerMinute(), dose == null ? null : dose.targetMgDl(),
                advice.activeUnits(), dose != null && dose.automatic(), advice.title(), advice.action(), recent(now, readings, events),
                advice.activeDoses().stream().map(d -> new Assistant.Dose(minutes(d.at(), now), d.units(), d.remainingUnits())).toList(),
                events.stream().filter(e -> "meal".equals(e.type()) && within(e, now, MEALS)).map(e -> new Assistant.Meal(minutes(e.effectiveAt(), now), e.consumedCarbsG())).toList(),
                hours.stream().filter(h -> Math.floorMod(h.hour() - hour, 24) < NEXT_HOURS).map(Ai::usual).toList());
        // Dakikalar her an değişir; aynı ölçüm ve kayıtlar için yorum yeniden istenmez.
        return ask("now", advice.basis() + advice.level() + hours.isEmpty(), advice.basis(), again, () -> {
            var note = assistant.now(data);
            var known = AiRules.known(json.writeValueAsString(data));
            if (note == null || !AiRules.allowed(note.summary(), known)) return null;
            return answer(note.summary(), points(note.points(), known), List.of(), advice.basis());
        });
    }

    AiAnswer estimate(DoseEstimate estimate, List<Report.Hour> hours, boolean again) {
        if (!on()) return off(null);
        if (estimate.blocked() != null || estimate.rows().stream().allMatch(r -> r.records().isEmpty())) {
            return AiAnswer.rules(tr("Yorumlanacak kadar uygun kayıt yok; yapay zekaya sorulmadı."), null);
        }
        var today = CareRules.instant(estimate.now()).atOffset(CareRules.TURKEY).toLocalDate();
        var data = new Assistant.EstimateData(estimate.days(), estimate.rows().stream().map(r -> new Assistant.Ratio(r.id(), r.title(), r.unit(), r.current(), r.value(), r.offer(), r.text(),
                r.records().stream().map(u -> {
                    var at = CareRules.instant(u.at()).atOffset(CareRules.TURKEY);
                    return new Assistant.Sample(ChronoUnit.DAYS.between(at.toLocalDate(), today), at.toLocalTime().truncatedTo(ChronoUnit.MINUTES).toString(), u.carbsG(), u.units(),
                            u.startMgDl(), u.endMgDl(), u.value());
                }).toList())).toList(), estimate.skipped().stream().map(s -> new Assistant.Unused(s.text(), s.count())).toList(), hours.stream().map(Ai::usual).toList());
        var sent = json.writeValueAsString(data);
        // Saatlik özet her ölçümle biraz kayar; yorumu yenilemeye değmez.
        return ask("estimate", json.writeValueAsString(new Assistant.EstimateData(data.days(), data.ratios(), data.unused(), List.of())), null, again, () -> {
            var note = assistant.estimate(data);
            var known = AiRules.known(sent);
            if (note == null || !AiRules.allowed(note.summary(), known)) return null;
            return answer(note.summary(), points(note.points(), known), proposals(estimate, note.proposals(), known), null);
        });
    }

    private AiAnswer ask(String kind, String data, String basis, boolean again, Work work) {
        var key = Texts.language() + data;
        var now = clock.instant();
        var last = kept.get(kind);
        if (!again && last != null && last.key().equals(key) && last.at().plus(KEEP).isAfter(now)) return last.answer();
        Runnable giveBack;
        try {
            giveBack = plans.take(Plans.Service.COMMENT);
        } catch (ResponseStatusException e) {
            // Yorum ek bir bilgidir; paket yetmeyince de ekran hata vermez, uygulamanın kendi sonucu görünür.
            return AiAnswer.rules(e.getReason(), basis);
        }
        var done = false;
        try {
            var answer = askOnce(kind, key, basis, now, work);
            done = "ai".equals(answer.by());
            return answer;
        } finally {
            if (!done) giveBack.run();
        }
    }

    private AiAnswer askOnce(String kind, String key, String basis, Instant now, Work work) {
        if (!count(now)) return AiAnswer.rules(tr("Bugünkü yapay zeka sınırı ({0} yorum) doldu. Ekrandaki sonuç uygulamanın kendi hesabıdır.", dailyLimit), basis);
        try {
            var answer = work.run();
            if (answer == null) {
                LoggerFactory.getLogger(Ai.class).warn("Yapay zeka yorumu sabit denetimden geçmedi, gösterilmedi");
                return AiAnswer.failed(tr("Yapay zekanın yanıtı güvenlik denetiminden geçmediği için gösterilmedi. Ekrandaki sonuç uygulamanın kendi hesabıdır."), basis);
            }
            // Yanıt beklenirken kapatıldıysa gösterilmez.
            if (!on()) return off(basis);
            kept.put(kind, new Kept(key, now, answer));
            return answer;
        } catch (Assistant.Unavailable e) {
            LoggerFactory.getLogger(Ai.class).warn("Yapay zeka yanıt vermedi: {}", e.getMessage());
            return AiAnswer.failed(tr("Yapay zekaya ulaşılamadı. Ekrandaki sonuç uygulamanın kendi hesabıdır."), basis);
        }
    }

    private synchronized boolean count(Instant now) {
        var today = now.atOffset(CareRules.TURKEY).toLocalDate();
        if (!today.equals(day)) {
            day = today;
            asked = 0;
        }
        if (asked >= dailyLimit) return false;
        asked++;
        return true;
    }

    private AiAnswer answer(String summary, List<String> points, List<AiAnswer.Proposal> proposals, String basis) {
        return new AiAnswer("ai", assistant.kind() == Assistant.Kind.test, null, summary.strip(), points, proposals, false, basis);
    }

    private static AiAnswer off(String basis) {
        return AiAnswer.rules(tr("Yapay zeka desteği kapalı."), basis);
    }

    private static List<String> points(List<String> points, java.util.Set<String> known) {
        return points == null ? List.of() : points.stream().filter(p -> AiRules.allowed(p, known)).map(String::strip).limit(4).toList();
    }

    /** Sınırı aşan değer kısılmaz, atılır: modelin yanlış anladığı bir satıra dayanıyor olabilir. */
    private static List<AiAnswer.Proposal> proposals(DoseEstimate estimate, List<Assistant.Proposed> proposed, java.util.Set<String> known) {
        var accepted = new ArrayList<AiAnswer.Proposal>();
        for (var p : proposed == null ? List.<Assistant.Proposed>of() : proposed) {
            var row = estimate.rows().stream().filter(r -> r.id().equals(p.id())).findFirst().orElse(null);
            if (row == null || !Double.isFinite(p.value()) || accepted.stream().anyMatch(a -> a.id().equals(p.id()))) continue;
            var to = row.towardsCurrent(BigDecimal.valueOf(p.value()));
            var numbers = new java.util.HashSet<>(known);
            numbers.add(AiRules.plain(to));
            if (row.accepts(to) && AiRules.allowed(p.reason(), numbers)) accepted.add(new AiAnswer.Proposal(row.id(), row.current(), to, p.reason().strip()));
        }
        return accepted;
    }

    private static List<Assistant.Reading> recent(Instant now, List<Glucose.Reading> readings, List<Event> events) {
        var all = new ArrayList<Assistant.Reading>();
        for (var r : readings) {
            if (!r.at().isAfter(now) && r.at().isAfter(now.minus(READINGS))) all.add(new Assistant.Reading(Duration.between(r.at(), now).toMinutes(), r.mgDl()));
        }
        for (var e : events) {
            if ("fingerstick".equals(e.type()) && within(e, now, READINGS)) all.add(new Assistant.Reading(minutes(e.effectiveAt(), now), e.value()));
        }
        return all.stream().distinct().sorted(Comparator.comparing(Assistant.Reading::minutesAgo).reversed()).toList();
    }

    private static boolean within(Event e, Instant now, Duration back) {
        var at = CareRules.instant(e.effectiveAt());
        return !at.isAfter(now) && at.isAfter(now.minus(back));
    }

    private static long minutes(String at, Instant now) {
        return Math.max(0, Duration.between(CareRules.instant(at), now).toMinutes());
    }

    private static Assistant.Usual usual(Report.Hour h) {
        return new Assistant.Usual(h.hour(), h.p10(), h.median(), h.p90(), h.days());
    }

    @Configuration
    static class Setup {
        /** Telefon ve web daha uzun bekler; yanıt geç kalırsa uygulamanın kendi sonucu zaten ekrandadır. */
        private static final Duration TIMEOUT = Duration.ofSeconds(45);

        @Bean
        static Assistant assistant(@Value("${ai.service}") Assistant.Kind kind, @Value("${ai.model}") String model, Mode mode, JsonMapper json) {
            return switch (kind) {
                case none -> new None();
                case test -> {
                    // Uydurma yorum gerçek kayıtların yanında görünmesin.
                    if (mode.personal()) throw new IllegalStateException("ai.service=test yalnız örnek kipte kullanılır");
                    yield new TestAssistant();
                }
                // Anahtar ANTHROPIC_API_KEY ortam değişkeninden okunur.
                case claude -> new ClaudeAssistant(new Once(), model, json);
            };
        }

        private static class Once implements java.util.function.Supplier<com.anthropic.client.AnthropicClient> {
            private com.anthropic.client.AnthropicClient client;

            @Override
            public synchronized com.anthropic.client.AnthropicClient get() {
                if (client == null) client = AnthropicOkHttpClient.builder().fromEnv().timeout(TIMEOUT).maxRetries(0).build();
                return client;
            }
        }
    }

    private static class None implements Assistant {
        @Override
        public Kind kind() {
            return Kind.none;
        }

        @Override
        public NowNote now(NowData data) throws Unavailable {
            throw new Unavailable("Servis bağlı değil");
        }

        @Override
        public EstimateNote estimate(EstimateData data) throws Unavailable {
            throw new Unavailable("Servis bağlı değil");
        }
    }
}
