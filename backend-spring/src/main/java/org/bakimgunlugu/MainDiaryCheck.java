package org.bakimgunlugu;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

/** Anahtar yanlışsa veya kayıtlar okunamıyorsa sunucu ilk istekte değil, açılırken durur. */
@Component
class MainDiaryCheck implements SmartInitializingSingleton {
    private final CurrentDiary current;
    private final Seal seal;
    private final Diary diary;
    private final Diaries diaries;

    MainDiaryCheck(CurrentDiary current, Seal seal, Diary diary, Diaries diaries) {
        this.current = current;
        this.seal = seal;
        this.diary = diary;
        this.diaries = diaries;
    }

    @Override
    public void afterSingletonsInstantiated() {
        current.run(CurrentDiary.MAIN, () -> {
            // Boş günlük anahtarı kullanmaz; yine de denetlenir.
            seal.id("");
            diary.events();
        });
        if (current.many()) diaries.seal();
    }
}
