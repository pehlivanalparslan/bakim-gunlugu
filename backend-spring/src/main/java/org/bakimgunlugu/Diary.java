package org.bakimgunlugu;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.bakimgunlugu.Model.Event;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/** Örnek kayıtlar (yalnız örnek kipte), kullanıcının kendi girdikleri, pompa ve Loop kayıtları (veritabanında) ve ayrı doz onayları (dosyada). */
@Component
class Diary {
    private final JsonMapper json;
    private final Path file;
    private final List<Event> samples;
    private final Entries entries;
    private final PumpEvents pumpEvents;
    private List<SeparateDoses> confirmed;
    private List<Event> events;

    Diary(JsonMapper json, Entries entries, PumpEvents pumpEvents, Mode mode, @Value("${separate-doses.file}") Path file) throws IOException {
        this.json = json;
        this.entries = entries;
        this.pumpEvents = pumpEvents;
        this.file = file.toAbsolutePath();
        samples = mode.personal() ? List.of() : readSamples();
        // Okunamayan dosya yok sayılmaz: onaylar sessizce kaybolacağına sunucu açılmaz.
        confirmed = Files.exists(this.file)
                ? List.of(json.readValue(Files.readString(this.file), SeparateDoses[].class)) : List.of();
        refresh();
    }

    private List<Event> readSamples() throws IOException {
        try (var in = new ClassPathResource("sample-events.json").getInputStream()) {
            var events = new ArrayList<>(Arrays.asList(json.readValue(in, Event[].class)));
            events.addAll(SampleGlucose.meals());
            return events;
        }
    }

    synchronized List<Event> events() {
        return events;
    }

    synchronized void saveEntry(UUID id, EntryInput entry, Instant now) {
        entries.save(id, entry, now);
        refresh();
    }

    synchronized void deleteEntry(UUID id) {
        entries.delete(id);
        refresh();
    }

    synchronized void replacePumpEvents(PumpEvents.Batch batch, Instant now) {
        if (pumpEvents.replace(batch, now)) refresh();
    }

    private void refresh() {
        var received = new ArrayList<>(samples);
        received.addAll(entries.all());
        received.addAll(pumpEvents.all());
        events = CareRules.reconcile(received, confirmed);
    }

    synchronized void confirmSeparate(String id, String otherId) throws IOException {
        var dose = find(id);
        var other = find(otherId);
        if (confirmed.stream().anyMatch(c -> c.covers(dose, other))) return;
        // Ekran eskiyse kullanıcının gördüğünden başka bir çift onaylanmasın.
        if (!otherId.equals(dose.possibleDuplicateOf()) || dose.separateConfirmable() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Bu iki kayıt ayrı doz olarak onaylanamaz");
        }
        var next = new ArrayList<>(confirmed);
        next.add(SeparateDoses.of(dose, other));
        save(next);
    }

    synchronized void withdrawSeparate(String id, String otherId) throws IOException {
        var dose = find(id);
        var other = find(otherId);
        save(confirmed.stream().filter(c -> !c.covers(dose, other)).toList());
    }

    private Event find(String id) {
        return events.stream().filter(e -> e.id().equals(id)).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Kayıt yok"));
    }

    /** Önce dosyaya yazılır; yazılamazsa toplam da değişmez. */
    private void save(List<SeparateDoses> next) throws IOException {
        Files.createDirectories(file.getParent());
        var temporary = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temporary, json.writeValueAsString(next));
        Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        confirmed = List.copyOf(next);
        refresh();
    }
}
