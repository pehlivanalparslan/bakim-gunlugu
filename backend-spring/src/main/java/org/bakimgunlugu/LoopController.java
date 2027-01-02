package org.bakimgunlugu;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.bakimgunlugu.LoopModel.Input;
import org.bakimgunlugu.LoopModel.LoopView;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Loop veya Trio'yu kişinin kendi hesaplarıyla kurmasına yardım; sunucu hiçbir şey derlemez ve imzalamaz. */
@RestController
@RequestMapping("/api/v1/loop-setup")
class LoopController {
    private final LoopSetup setup;
    private final Clock clock;

    LoopController(LoopSetup setup, Clock clock) {
        this.setup = setup;
        this.clock = clock;
    }

    @GetMapping
    LoopView view() {
        return setup.view(now());
    }

    /** Durumun tamamını değiştirir. */
    @PutMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    LoopView save(@RequestBody Input input) {
        setup.save(input, now());
        return setup.view(now());
    }

    @PostMapping("/check")
    LoopView check() {
        return setup.check(now());
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete() {
        setup.delete();
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }
}
