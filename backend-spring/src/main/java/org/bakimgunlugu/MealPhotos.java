package org.bakimgunlugu;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.bakimgunlugu.HealthModel.FileInfo;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Elle girilen öğün kaydının fotoğrafları. Karbonhidrat tahmininde kullanılan fotoğraf buraya kendiliğinden gelmez; kişi ekler. */
@Component
class MealPhotos {
    static final int MAX = 3;

    enum Added { DONE, NO_MEAL, TOO_MANY, FULL }

    private record Row(String entry, FileInfo info) {}

    private final JdbcClient db;
    private final Seal seal;
    private final JsonMapper json;
    private final DocumentStore store;
    private final SharedState shared;
    private final FileSpace space;
    private final Entries entries;
    private final Clock clock;

    MealPhotos(JdbcClient db, Seal seal, JsonMapper json, DocumentStore store, SharedState shared, FileSpace space, Entries entries, Clock clock) {
        this.db = db;
        this.seal = seal;
        this.json = json;
        this.store = store;
        this.shared = shared;
        this.space = space;
        this.entries = entries;
        this.clock = clock;
    }

    /** limit: belgelerle ortak alanın baytı; null ise sınır yoktur. Aynı kimlikle yinelenen gönderim ikinci fotoğraf oluşturmaz. */
    Added add(UUID entry, UUID photo, byte[] jpeg, Long limit) {
        return shared.change(HealthFile.SHARED, previous -> {
            if (!entries.isMeal(entry)) return Added.NO_MEAL;
            if (of(entry).stream().filter(id -> !id.equals(photo.toString())).count() >= MAX) return Added.TOO_MANY;
            var name = fileName(entry, photo);
            if (limit != null && space.usedExcept(name) + jpeg.length > limit) return Added.FULL;
            store.put(name, seal.close(name, jpeg));
            var info = new FileInfo(photo.toString(), MediaType.IMAGE_JPEG_VALUE, jpeg.length, clock.instant().toString());
            db.sql("INSERT INTO sealed_photo (entry, id, info) VALUES (:entry, :id, :info) ON CONFLICT (entry, id) DO UPDATE SET info = excluded.info")
                    .param("entry", entry.toString()).param("id", photo.toString()).param("info", seal.close(name + "/info", json.writeValueAsBytes(info))).update();
            return Added.DONE;
        });
    }

    Optional<byte[]> photo(UUID entry, UUID photo) {
        var name = fileName(entry, photo);
        return store.get(name).map(sealed -> seal.open(name, sealed));
    }

    /** Eklenme sırasında. */
    List<String> of(UUID entry) {
        return all().getOrDefault(entry.toString(), List.of());
    }

    /** Öğün kimliğine göre fotoğraf kimlikleri, eklenme sırasında. */
    Map<String, List<String>> all() {
        return db.sql("SELECT entry, id, info FROM sealed_photo").query((row, n) -> new Row(row.getString("entry"),
                        json.readValue(seal.open(fileName(row.getString("entry"), row.getString("id")) + "/info", row.getBytes("info")), FileInfo.class))).list().stream()
                .sorted(java.util.Comparator.comparing(r -> java.time.Instant.parse(r.info().addedAt())))
                .collect(Collectors.groupingBy(Row::entry, Collectors.mapping(r -> r.info().id(), Collectors.toList())));
    }

    void delete(UUID entry, UUID photo) {
        delete(entry, List.of(photo.toString()));
    }

    /** Öğün silindi veya başka türde bir kayda çevrildi. */
    void deleteAll(UUID entry) {
        var photos = db.sql("SELECT id FROM sealed_photo WHERE entry = :entry").param("entry", entry.toString()).query(String.class).list();
        if (!photos.isEmpty()) delete(entry, photos);
    }

    private void delete(UUID entry, List<String> photos) {
        shared.change(HealthFile.SHARED, previous -> {
            photos.forEach(id -> db.sql("DELETE FROM sealed_photo WHERE entry = :entry AND id = :id").param("entry", entry.toString()).param("id", id).update());
            return null;
        });
        photos.forEach(id -> store.delete(fileName(entry, id)));
    }

    static String fileName(Object entry, Object photo) {
        return "meal-photo/" + entry + "/" + photo;
    }
}
