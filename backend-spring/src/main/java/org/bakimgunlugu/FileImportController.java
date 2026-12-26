package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.bakimgunlugu.ImportDates.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Üreticinin sitesinden indirilen CSV dosyasının günlüğe aktarılması. */
@RestController
@RequestMapping("/api/v1/imports")
class FileImportController {
    /** CareLink'in bir yıllık dosyası yaklaşık 20 MB'tır. */
    private static final int MAX_BYTES = 30_000_000;

    private final FileImport files;
    private final Mode mode;
    private final Clock clock;

    FileImportController(FileImport files, Mode mode, Clock clock) {
        this.files = files;
        this.mode = mode;
        this.clock = clock;
    }

    @GetMapping
    List<FileImport.Imported> list() {
        return mode.personal() ? files.list() : List.of();
    }

    /** Hiçbir şey saklamaz. */
    @PostMapping(path = "/preview", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    FileImport.View preview(@RequestParam(name = "dateOrder", required = false) String order, InputStream body) throws IOException {
        return files.preview(bytes(body), order(order), now());
    }

    @PutMapping(consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    FileImport.View save(@RequestParam(name = "dateOrder", required = false) String order, InputStream body) throws IOException {
        return files.save(bytes(body), order(order), now());
    }

    /** Kaynağın dosyadan alınmış bütün kayıtlarını siler; elle girilenlere ve canlı kaynaklara dokunmaz. */
    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@RequestParam("source") String source) {
        requirePersonal();
        files.delete(source);
    }

    private byte[] bytes(InputStream body) throws IOException {
        requirePersonal();
        var bytes = body.readNBytes(MAX_BYTES + 1);
        if (bytes.length > MAX_BYTES) throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE, tr("Dosya 30 MB'tan büyük olamaz. Daha kısa bir dönem indirin"));
        return bytes;
    }

    private static Order order(String code) {
        return code == null ? null : Order.of(code);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }

    /** Örnek kip giriş istemez; gerçek sağlık verisi oraya yazılmamalıdır. */
    private void requirePersonal() {
        if (!mode.personal()) throw new ResponseStatusException(HttpStatus.CONFLICT, tr("Dosya yalnız kişisel günlüğe aktarılır"));
    }
}
