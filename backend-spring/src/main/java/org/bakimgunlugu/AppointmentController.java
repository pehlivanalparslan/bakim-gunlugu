package org.bakimgunlugu;

import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Uzman randevuları. Bölüm kapalıyken yalnız ilk adres yanıt verir ve kapalı olduğunu söyler. */
@RestController
@RequestMapping("/api/v1/appointments")
class AppointmentController {
    private final Appointments appointments;

    AppointmentController(Appointments appointments) {
        this.appointments = appointments;
    }

    @GetMapping
    Appointments.AppointmentsView view(Person person) {
        return appointments.view(person);
    }

    @GetMapping("/professionals")
    List<Professionals.View> professionals(@RequestParam("type") String visit) {
        return appointments.offered(visit);
    }

    /** Kimliği istemci üretir: yanıtı kaybolan istek yinelenince ikinci bir randevu oluşmaz. */
    @PutMapping(path = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void book(@PathVariable("id") UUID id, @RequestBody Appointments.Booking input, Person person) {
        appointments.book(person, id, input);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void cancel(@PathVariable("id") UUID id) {
        appointments.cancel(id);
    }

    @PutMapping(path = "/{id}/sharing", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void share(@PathVariable("id") UUID id, @RequestBody Appointments.SharingInput input, Person person) {
        appointments.share(person, id, input);
    }

    @DeleteMapping("/{id}/sharing")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void stopSharing(@PathVariable("id") UUID id) {
        appointments.stopSharing(id);
    }

    @GetMapping("/{id}/shared")
    Appointments.Shared shared(@PathVariable("id") UUID id, Person person) {
        return appointments.visible(person, id);
    }

    /** Seçim adreste görünmesin diye POST'tur. */
    @PostMapping(path = "/preview", consumes = MediaType.APPLICATION_JSON_VALUE)
    Appointments.Shared preview(@RequestBody Appointments.SharingInput input, Person person) {
        return appointments.preview(person, input);
    }

    /** Belge kısa ömürlüdür ve hiçbir yerde saklanmaz; her katılmada yeniden alınır. */
    @PostMapping("/{id}/join")
    Appointments.Call join(@PathVariable("id") UUID id, Person person) {
        return appointments.join(person, id);
    }
}
