package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Kullanıcının hedef aralığı (iki sınır da aralıktadır) ve ölçülen sürenin en az yüzde kaçında aralıkta kalmak istediği. */
record Target(Integer lowMgDl, Integer highMgDl, Integer goalPercent) {
    /** Çoğu yetişkin için yaygın hedef: ADA Standards of Care 2026, Tablo 6.2 (https://pmc.ncbi.nlm.nih.gov/articles/PMC12690178). */
    static final Target GENERAL = new Target(70, 180, 70);

    void check() {
        require(lowMgDl != null && lowMgDl >= 60 && lowMgDl <= 110, tr("Alt sınır 60 ile 110 mg/dL arasında olmalı"));
        require(highMgDl != null && highMgDl >= 120 && highMgDl <= 240, tr("Üst sınır 120 ile 240 mg/dL arasında olmalı"));
        require(goalPercent != null && goalPercent >= 10 && goalPercent <= 100, tr("Hedef süre yüzde 10 ile 100 arasında olmalı"));
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
