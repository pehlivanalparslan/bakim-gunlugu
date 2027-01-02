package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/attention")
class AttentionController {
    record Input(Attention.Kind kind) {}

    private final Attention attention;
    private final PhoneAlerts phones;
    private final FamilyFeed feed;

    AttentionController(Attention attention, PhoneAlerts phones, FamilyFeed feed) {
        this.attention = attention;
        this.phones = phones;
        this.feed = feed;
    }

    @GetMapping
    Attention.View view(Person person) {
        return attention.view(person);
    }

    @PutMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void tell(Person person, @RequestBody Input input) {
        if (input.kind() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, tr("Haberin türü eksik"));
        if (!attention.tell(person, input.kind())) return;
        phones.news(person, input.kind());
        feed.signal(person, input.kind());
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void withdraw(Person person) {
        attention.withdraw(person);
        feed.withdrawSignal(person);
    }
}
