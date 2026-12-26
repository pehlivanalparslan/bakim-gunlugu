package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/phone-alerts")
class PhoneAlertsController {
    private final Mode mode;
    private final PhoneAlerts phones;

    PhoneAlertsController(Mode mode, PhoneAlerts phones) {
        this.mode = mode;
        this.phones = phones;
    }

    @PutMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void save(Person person, @RequestBody PhoneAlerts.Input input) {
        if (!mode.personal()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, tr("Örnek kipte yoktur"));
        phones.save(person, input);
    }
}
