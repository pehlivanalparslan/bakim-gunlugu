package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Öğün kaydının fotoğrafları. Öğünü görebilen kişi fotoğrafını da görür; geçmiş günün fotoğrafı için geçmiş izni de gerekir. */
@RestController
@RequestMapping("/api/v1/entries/{entry}/photos")
class MealPhotoController {
    private static final int MAX_BYTES = 5_000_000;

    private final MealPhotos photos;
    private final Diary diary;
    private final Plans plans;
    private final Clock clock;

    MealPhotoController(MealPhotos photos, Diary diary, Plans plans, Clock clock) {
        this.photos = photos;
        this.diary = diary;
        this.plans = plans;
        this.clock = clock;
    }

    @GetMapping
    List<String> list(Person person, @PathVariable("entry") UUID entry) {
        requireVisible(person, entry);
        return photos.of(entry);
    }

    @GetMapping("/{photo}")
    ResponseEntity<byte[]> photo(Person person, @PathVariable("entry") UUID entry, @PathVariable("photo") UUID photo) {
        requireVisible(person, entry);
        var bytes = photos.photo(entry, photo).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, tr("Fotoğraf bulunamadı")));
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"ogun.jpg\"").body(bytes);
    }

    @PutMapping(path = "/{photo}", consumes = MediaType.IMAGE_JPEG_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void add(Person person, @PathVariable("entry") UUID entry, @PathVariable("photo") UUID photo, InputStream body) throws IOException {
        requireVisible(person, entry);
        var bytes = body.readNBytes(MAX_BYTES + 1);
        if (bytes.length > MAX_BYTES) throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE, tr("Fotoğraf 5 MB'tan büyük olamaz"));
        var clean = JpegPhoto.clean(bytes).orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, tr("Fotoğraf JPEG olmalı")));
        var limit = plans.documentBytes();
        switch (photos.add(entry, photo, clean, limit)) {
            case NO_MEAL -> throw noMeal();
            case TOO_MANY -> throw new ResponseStatusException(HttpStatus.CONFLICT, tr("Bir öğüne en çok {0} fotoğraf eklenebilir", MealPhotos.MAX));
            case FULL -> throw plans.documentsFull(limit);
            case DONE -> { }
        }
    }

    @DeleteMapping("/{photo}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(Person person, @PathVariable("entry") UUID entry, @PathVariable("photo") UUID photo) {
        requireVisible(person, entry);
        photos.delete(entry, photo);
    }

    private void requireVisible(Person person, UUID id) {
        var entry = diary.events().stream().filter(e -> e.id().equals(id.toString()) && "meal".equals(e.type())).findFirst().orElseThrow(MealPhotoController::noMeal);
        if (!CareRules.day(entry.effectiveAt()).equals(Glucose.day(clock.instant()))) person.require(Permission.HISTORY, tr("Geçmiş günler sizinle paylaşılmıyor"));
    }

    private static ResponseStatusException noMeal() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, tr("Öğün kaydı bulunamadı"));
    }
}
