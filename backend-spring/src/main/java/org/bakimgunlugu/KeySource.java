package org.bakimgunlugu;

import java.io.IOException;
import java.util.Optional;

/** Kayıtların şifre anahtarının durduğu yer. */
interface KeySource {
    /** Anahtar henüz yoksa boştur. */
    Optional<String> read() throws IOException;

    /** Yalnız hiç kayıt yokken çağrılır. */
    void create(String key) throws IOException;

    /** Hata iletisinde görünür; anahtarın kendisini içermez. */
    String place();
}
