package org.bakimgunlugu;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** Kullanıcının şifreli saklanan ayarları ve ayrı doz onayları. */
@Repository
class Settings {
    private static final String TARGET = "target";
    private static final String SLEEP_HOURS = "sleep-hours";
    private static final String DOSE = "dose";
    private static final String DOSE_PREVIOUS = "dose-previous";
    private static final String OWNER_NAME = "owner-name";
    private static final String AI = "ai";
    private static final String CONSENT = "consent";
    private static final String LOOP = "loop-setup";
    private static final String SEPARATE_DOSES = "separate-doses";

    private final JdbcClient db;
    private final Seal seal;
    private final JsonMapper json;

    Settings(JdbcClient db, Seal seal, JsonMapper json) {
        this.db = db;
        this.seal = seal;
        this.json = json;
    }

    Target target() {
        return ownTarget().orElse(Target.GENERAL);
    }

    /** Yalnız kişinin belirlediği; genel aralık kişisel hedef gibi gösterilmesin diye ayrıdır. */
    Optional<Target> ownTarget() {
        return read(TARGET, Target.class);
    }

    void saveTarget(Target target) {
        save(TARGET, target);
    }

    /** Girilmediyse boştur. */
    Optional<SleepHours> sleepHours() {
        return read(SLEEP_HOURS, SleepHours.class);
    }

    void saveSleepHours(SleepHours hours) {
        save(SLEEP_HOURS, hours);
    }

    /** Girilmediyse boştur; varsayılan değer yoktur. */
    Optional<DoseSettings> dose() {
        return read(DOSE, DoseSettings.class);
    }

    /** Oranlar değişiyorsa öncekiler geri alınabilsin diye saklanır. */
    void saveDose(DoseSettings dose, Instant now) {
        dose().filter(old -> !old.samePeriods(dose)).ifPresent(old -> save(DOSE_PREVIOUS, new DoseEstimate.Previous(CareRules.iso(now), old.periods())));
        save(DOSE, dose);
    }

    Optional<DoseEstimate.Previous> previousDose() {
        return read(DOSE_PREVIOUS, DoseEstimate.Previous.class);
    }

    /** Hiç kaydedilmediyse boştur. */
    Optional<List<SeparateDoses>> separateDoses() {
        return read(SEPARATE_DOSES, SeparateDoses[].class).map(List::of);
    }

    void saveSeparateDoses(List<SeparateDoses> confirmed) {
        save(SEPARATE_DOSES, confirmed);
    }

    /** Hiç seçilmediyse boştur; yapay zeka desteği kapalı sayılır. */
    Optional<AiAnswer.Saved> ai() {
        return read(AI, AiAnswer.Saved.class);
    }

    void saveAi(AiAnswer.Saved choice) {
        save(AI, choice);
    }

    /** Günlük sahibinin ötekilere görünen adı. */
    Optional<String> ownerName() {
        return read(OWNER_NAME, String.class);
    }

    void saveOwnerName(String name) {
        save(OWNER_NAME, name);
    }

    Optional<Consent.Given> consent() {
        return read(CONSENT, Consent.Given.class);
    }

    void saveConsent(Consent.Given given) {
        save(CONSENT, given);
    }

    void deleteConsent() {
        delete(CONSENT);
    }

    /** Hiç açılmadıysa boştur. */
    Optional<LoopModel.Saved> loop() {
        return read(LOOP, LoopModel.Saved.class);
    }

    void saveLoop(LoopModel.Saved saved) {
        save(LOOP, saved);
    }

    void deleteLoop() {
        delete(LOOP);
    }

    private void delete(String id) {
        db.sql("DELETE FROM sealed_setting WHERE id = :id").param("id", id).update();
    }

    private <T> Optional<T> read(String id, Class<T> type) {
        return db.sql("SELECT payload FROM sealed_setting WHERE id = :id").param("id", id)
                .query((row, n) -> json.readValue(seal.open(id, row.getBytes("payload")), type)).optional();
    }

    private void save(String id, Object value) {
        db.sql("INSERT INTO sealed_setting (id, payload) VALUES (:id, :payload) ON CONFLICT (id) DO UPDATE SET payload = excluded.payload")
                .param("id", id).param("payload", seal.close(id, json.writeValueAsBytes(value))).update();
    }
}
