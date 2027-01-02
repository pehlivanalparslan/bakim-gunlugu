package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import org.bakimgunlugu.Model.Event;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Örnek kayıtlar (yalnız örnek kipte), kullanıcının kendi girdikleri, pompa ve Loop kayıtları, dosyadan alınanlar ve ayrı doz onayları.
 * Tekilleştirilmiş liste bellekte tutulur; sunucunun başka bir kopyası yazdıysa yeniden okunur.
 */
@DiaryScoped
@Component
class Diary {
    private static final String SHARED = "diary";
    private static final long UNKNOWN = -1;

    private final JsonMapper json;
    private final List<Event> samples;
    private final Entries entries;
    private final PumpEvents pumpEvents;
    private final ImportedRecords imported;
    private final Settings settings;
    private final SharedState shared;
    private long revision = UNKNOWN;
    private List<Event> events;

    Diary(JsonMapper json, Entries entries, PumpEvents pumpEvents, ImportedRecords imported, Settings settings, SharedState shared, Mode mode,
            @Value("${separate-doses.file}") String oldFile) throws IOException {
        this.json = json;
        this.entries = entries;
        this.pumpEvents = pumpEvents;
        this.imported = imported;
        this.settings = settings;
        this.shared = shared;
        samples = mode.personal() ? List.of() : readSamples();
        if (!oldFile.isBlank()) importOldFile(Path.of(oldFile));
        events();
    }

    private List<Event> readSamples() throws IOException {
        try (var in = new ClassPathResource("sample-events.json").getInputStream()) {
            var events = new ArrayList<>(Arrays.asList(json.readValue(in, Event[].class)));
            events.addAll(SampleGlucose.meals());
            return events;
        }
    }

    /** Onaylar önceden dosyadaydı. Okunamayan dosya yok sayılmaz: onaylar sessizce kaybolacağına sunucu açılmaz. */
    private void importOldFile(Path file) throws IOException {
        if (settings.separateDoses().isPresent() || Files.notExists(file)) return;
        settings.saveSeparateDoses(List.of(json.readValue(Files.readString(file), SeparateDoses[].class)));
    }

    synchronized List<Event> events() {
        // Sayaç önce okunur: arada yazılan kayıt en kötü durumda bir kez daha okunur, atlanmaz.
        var current = shared.current(SHARED);
        if (current != revision) {
            load();
            revision = current;
        }
        return events;
    }

    /** Pompa kayıtları geride kaldıysa nedenleri; varsa etkisi süren insülin bilinmiyor sayılır. */
    synchronized List<String> latePumps(Instant now) {
        events();
        return pumpEvents.late(now);
    }

    synchronized List<PumpGaps.Gap> pumpGaps(Instant now) {
        return PumpGaps.of(events(), pumpEvents.readAt(), now);
    }

    /** Tek kopyada da sırayla yapılması gereken, günlüğün kendisini de değiştirebilen iş. */
    synchronized <T> T locked(Supplier<T> work) {
        return work.get();
    }

    void saveEntry(UUID id, EntryInput entry, Instant now) {
        change(() -> entries.save(id, entry, now));
    }

    void deleteEntry(UUID id) {
        change(() -> entries.delete(id));
    }

    void replacePumpEvents(PumpEvents.Batch batch, Instant now) {
        change(() -> pumpEvents.replace(batch, now));
    }

    /** `select`, günlüğün güncel kayıtlarına bakıp dosyadan eklenecekleri seçer. */
    void addImported(String source, Function<List<Event>, List<ImportedRecords.Stored>> select) {
        change(() -> imported.add(source, select.apply(events)));
    }

    void deleteImported(String source) {
        change(() -> imported.deleteSource(source));
    }

    void confirmSeparate(String id, String otherId) {
        change(() -> {
            var dose = find(id);
            var other = find(otherId);
            var confirmed = confirmed();
            if (confirmed.stream().anyMatch(c -> c.covers(dose, other))) return;
            // Ekran eskiyse kullanıcının gördüğünden başka bir çift onaylanmasın.
            if (!otherId.equals(dose.possibleDuplicateOf()) || dose.separateConfirmable() == null) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, tr("Bu iki kayıt ayrı doz olarak onaylanamaz"));
            }
            var next = new ArrayList<>(confirmed);
            next.add(SeparateDoses.of(dose, other));
            settings.saveSeparateDoses(next);
        });
    }

    void withdrawSeparate(String id, String otherId) {
        change(() -> {
            var dose = find(id);
            var other = find(otherId);
            settings.saveSeparateDoses(confirmed().stream().filter(c -> !c.covers(dose, other)).toList());
        });
    }

    /** `work` güncel listeyi görür. Yazma tamamlanmadıysa bellekteki listeye güvenilmez, yeniden okunur. */
    private synchronized void change(Runnable work) {
        var known = revision;
        revision = UNKNOWN;
        var next = shared.change(SHARED, previous -> {
            if (previous != known) load();
            work.run();
            reconcile();
            return previous + 1;
        });
        revision = next;
    }

    private void load() {
        pumpEvents.reload();
        reconcile();
    }

    private void reconcile() {
        var received = new ArrayList<>(samples);
        received.addAll(entries.all());
        received.addAll(pumpEvents.all());
        received.addAll(imported.all());
        events = CareRules.reconcile(received, confirmed());
    }

    private List<SeparateDoses> confirmed() {
        return settings.separateDoses().orElse(List.of());
    }

    private Event find(String id) {
        return events.stream().filter(e -> e.id().equals(id)).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, tr("Kayıt yok")));
    }
}
