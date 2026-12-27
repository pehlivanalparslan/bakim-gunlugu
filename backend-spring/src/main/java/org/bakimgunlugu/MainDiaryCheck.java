package org.bakimgunlugu;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

/** Anahtar yanlışsa veya kayıtlar okunamıyorsa sunucu ilk istekte değil, açılırken durur. */
@Component
class MainDiaryCheck implements SmartInitializingSingleton {
    private final CurrentDiary current;
    private final Seal seal;
    private final Diary diary;

    MainDiaryCheck(CurrentDiary current, Seal seal, Diary diary) {
        this.current = current;
        this.seal = seal;
        this.diary = diary;
    }

    @Override
    public void afterSingletonsInstantiated() {
        current.run(CurrentDiary.MAIN, () -> {
            // Boş günlük anahtarı kullanmaz; yine de denetlenir.
            seal.id("");
            diary.events();
        });
    }
}
