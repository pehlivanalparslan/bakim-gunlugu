package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;
import static org.bakimgunlugu.Texts.trKey;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Kişinin kendi verisini indirmesi. AccessRules'ta yazmadığı için yalnız günlük sahibi. */
@RestController
class DiaryExportController {
    private final Mode mode;
    private final DiaryExport export;
    private final AccessLog log;

    DiaryExportController(Mode mode, DiaryExport export, AccessLog log) {
        this.mode = mode;
        this.export = export;
        this.log = log;
    }

    @GetMapping("/api/v1/export")
    void download(Person person, HttpServletResponse response) throws IOException {
        if (!mode.personal()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, tr("Örnek kipte yoktur"));
        log.event(person, trKey("Bütün kayıtlar indirildi"));
        response.setContentType("application/zip");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + export.fileName() + "\"");
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        export.write(response.getOutputStream());
    }
}
