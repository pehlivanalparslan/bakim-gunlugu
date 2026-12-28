package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.trOf;
import static org.bakimgunlugu.Texts.tr;

import java.io.IOException;
import java.time.Instant;
import org.bakimgunlugu.LivePushStore.Saved;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Sensörden uzaktaki iPhone'un güncellenmesini açar ve kapatır; işi LivePushWorker yapar.
 * Kaynağın girişi yalnız kullanıcı telefonda açarsa buraya gelir ve şifreli saklanır.
 */
@RestController
@RequestMapping("/api/v1/live-push")
class LivePush {
    record Request(LiveSource.Login login, String person, String startToken) {}

    record Reply(String channel) {}

    /** `ready`: Apple anahtarı ayarlı. `problem`: güncelleme durduysa nedeni. */
    record Status(boolean ready, boolean on, String problem) {}

    private static final Logger LOG = LoggerFactory.getLogger(LivePush.class);

    private final Mode mode;
    private final ApplePush apple;
    private final LivePushStore store;
    private final CurrentDiary current;
    private final Diaries diaries;

    LivePush(Mode mode, ApplePush apple, LivePushStore store, CurrentDiary current, Diaries diaries) {
        this.mode = mode;
        this.apple = apple;
        this.store = store;
        this.current = current;
        this.diaries = diaries;
    }

    @GetMapping
    Status status() {
        var state = store.state();
        return new Status(apple.ready(), state.on(), state.problem() == null ? null : trOf(state.problem()));
    }

    /** Telefon, etkinliği başlattığında veya giriş değiştiğinde çağırır. */
    @PutMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    Reply turnOn(@RequestBody Request input) {
        if (!mode.personal()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, tr("Örnek kipte yoktur"));
        if (!apple.ready()) throw new ResponseStatusException(HttpStatus.CONFLICT, tr("Sunucuda Apple bildirim anahtarı ayarlı değil"));
        if (input.login() == null || !input.login().valid()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, tr("Kaynak girişi eksik"));
        if (input.startToken() != null && !input.startToken().matches("[0-9a-f]{32,400}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, tr("Telefon anahtarı geçersiz"));
        }
        // Kaynak değişince eski kanaldaki telefon yeni kişinin değerini almasın.
        var known = store.load().filter(saved -> saved.login().equals(input.login())).map(Saved::channel);
        var channel = known.isPresent() ? known.get() : createChannel();
        // Kilit ekranında kimin şekeri olduğu telefondaki ada bırakılmaz.
        var person = current.many() ? diaries.name(current.id()) : input.person();
        store.save(new Saved(input.login(), person, input.startToken(), channel, Instant.now().getEpochSecond(), Texts.language()));
        return new Reply(channel);
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void turnOff() {
        store.delete();
    }

    private String createChannel() {
        try {
            return apple.createChannel();
        } catch (IOException e) {
            LOG.warn("Apple kanalı açılamadı: {}", e.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, tr("Apple bildirim hizmetine ulaşılamadı"));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, tr("Sunucu kapanıyor"));
        }
    }
}
