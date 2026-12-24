package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

/** Kişinin alışılmış uyku ve uyanma saati ("23:30"). Varsayılan değer yoktur. */
record SleepHours(String sleepAt, String wakeAt) {
    void check() {
        for (var time : new String[] {sleepAt, wakeAt}) {
            CareInput.require(time != null && time.matches("([01][0-9]|2[0-3]):[0-5][0-9]"), tr("Uyku ve uyanma saatini yazın, örneğin 23:30"));
        }
        CareInput.require(!sleepAt.equals(wakeAt), tr("Uyku ve uyanma saati aynı olamaz"));
    }
}
