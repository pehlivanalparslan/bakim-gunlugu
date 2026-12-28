package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.bakimgunlugu.HealthFile.Content;
import org.bakimgunlugu.HealthInput.DocumentInput;
import org.bakimgunlugu.HealthInput.Import;
import org.bakimgunlugu.HealthInput.MeasureInput;
import org.bakimgunlugu.HealthModel.HealthView;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/health")
class HealthController {
    /** İstemciler fotoğrafı küçültür; sınır daha çok taranmış PDF içindir. */
    private static final int MAX_BYTES = 15_000_000;

    private final HealthFile health;
    private final Care care;
    private final Mode mode;
    private final Plans plans;
    private final Clock clock;

    HealthController(HealthFile health, Care care, Mode mode, Plans plans, Clock clock) {
        this.health = health;
        this.care = care;
        this.mode = mode;
        this.plans = plans;
        this.clock = clock;
    }

    @GetMapping
    HealthView view(Person person) {
        // HbA1c bakım kayıtlarından gelir; onlar paylaşılmıyorsa burada da görünmez.
        return health.view(today(), care.view(clock.instant().truncatedTo(ChronoUnit.SECONDS), person).records());
    }

    /** Kimliği istemci üretir: yanıtı kaybolan istek yinelenince ikinci bir belge oluşmaz. Dosyalara dokunmaz. */
    @PutMapping(path = "/documents/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void saveDocument(@PathVariable("id") UUID id, @RequestBody DocumentInput input) {
        input.check(today());
        health.saveDocument(id, input);
    }

    @DeleteMapping("/documents/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteDocument(@PathVariable("id") UUID id) {
        health.deleteDocument(id);
    }

    @PutMapping(path = "/documents/{id}/files/{file}", consumes = {MediaType.IMAGE_JPEG_VALUE, MediaType.APPLICATION_PDF_VALUE})
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void addFile(@PathVariable("id") UUID id, @PathVariable("file") UUID file, @RequestHeader(HttpHeaders.CONTENT_TYPE) MediaType type, InputStream body)
            throws IOException {
        var bytes = body.readNBytes(MAX_BYTES + 1);
        if (bytes.length > MAX_BYTES) throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE, tr("Dosya 15 MB'tan büyük olamaz"));
        var pdf = MediaType.APPLICATION_PDF.isCompatibleWith(type);
        // İçerik türü istemciden gelir; tarayıcının açacağı dosyanın gerçekten o tür olduğu denetlenir.
        if (!startsWith(bytes, pdf ? new int[] {'%', 'P', 'D', 'F', '-'} : new int[] {0xff, 0xd8, 0xff})) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, tr("Dosya PDF veya JPEG olmalı"));
        }
        var limit = plans.documentBytes();
        switch (health.addFile(id, file, new Content(pdf ? MediaType.APPLICATION_PDF_VALUE : MediaType.IMAGE_JPEG_VALUE, bytes), limit)) {
            case NO_DOCUMENT -> throw new ResponseStatusException(HttpStatus.NOT_FOUND, tr("Belge bulunamadı"));
            case TOO_MANY -> throw new ResponseStatusException(HttpStatus.CONFLICT, tr("Bir belgeye en çok 10 dosya eklenebilir"));
            case FULL -> throw plans.documentsFull(limit);
            case DONE -> { }
        }
    }

    @GetMapping("/documents/{id}/files/{file}")
    ResponseEntity<byte[]> file(@PathVariable("id") UUID id, @PathVariable("file") UUID file) {
        var content = health.file(id, file).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, tr("Dosya bulunamadı")));
        var name = content.type().equals(MediaType.APPLICATION_PDF_VALUE) ? "belge.pdf" : "belge.jpg";
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(content.type())).header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + name + "\"")
                .body(content.bytes());
    }

    @DeleteMapping("/documents/{id}/files/{file}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteFile(@PathVariable("id") UUID id, @PathVariable("file") UUID file) {
        health.deleteFile(id, file);
    }

    @PutMapping(path = "/measures/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void saveMeasure(@PathVariable("id") UUID id, @RequestBody MeasureInput input) {
        input.check(today());
        health.saveMeasure(id, input);
    }

    @DeleteMapping("/measures/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteMeasure(@PathVariable("id") UUID id) {
        health.deleteMeasure(id);
    }

    @PutMapping(path = "/imports", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void saveImport(@RequestBody Import data) {
        // Telefonun gerçek sağlık verisi girişsiz örnek sunucuya yazılmaz.
        if (!mode.personal()) throw new ResponseStatusException(HttpStatus.CONFLICT, tr("Telefondaki sağlık verisi yalnız kişisel günlüğe aktarılır"));
        data.check(today());
        health.saveImport(data);
    }

    @DeleteMapping("/imports")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteImport(@RequestParam("source") String source) {
        health.deleteImport(source);
    }

    private LocalDate today() {
        return clock.instant().atOffset(CareRules.TURKEY).toLocalDate();
    }

    private static boolean startsWith(byte[] bytes, int[] prefix) {
        if (bytes.length < prefix.length) return false;
        for (var i = 0; i < prefix.length; i++) {
            if ((bytes[i] & 0xff) != prefix[i]) return false;
        }
        return true;
    }
}
