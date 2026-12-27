package org.bakimgunlugu;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Cloud Scheduler gibi bir zamanlayıcı dakikada bir çağırır. Oturum istemez, kodu ister; yanıtı hiçbir bilgi içermez. */
@RestController
@ConditionalOnExpression("${push.worker} and !'${push.tick-code}'.isBlank()")
class PushTick {
    static final String PATH = "/api/v1/push-tick";
    private static final int MIN_CODE = 32;

    private final LivePushWorker worker;
    private final byte[] code;

    PushTick(LivePushWorker worker, @Value("${push.tick-code}") String code) {
        if (code.strip().length() < MIN_CODE) throw new IllegalStateException("push.tick-code en az " + MIN_CODE + " karakter olmalı");
        this.worker = worker;
        this.code = code.strip().getBytes(StandardCharsets.UTF_8);
    }

    @PostMapping(PATH)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void tick(@RequestHeader(name = "Push-Tick-Code", required = false) String given) throws InterruptedException {
        if (given == null || !MessageDigest.isEqual(code, given.getBytes(StandardCharsets.UTF_8))) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        worker.wake();
    }
}
