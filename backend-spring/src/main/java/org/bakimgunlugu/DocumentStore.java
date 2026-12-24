package org.bakimgunlugu;

import java.util.Optional;

/**
 * Belge dosyalarının durduğu yer. İçerik buraya gelmeden önce {@link Seal} ile şifrelenir; depo düz içeriği hiç görmez.
 * Kimlik yalnız rastgele kimliklerden oluşur ve nesne deposunda olduğu gibi kullanılabilir.
 */
interface DocumentStore {
    /** Aynı kimlik varsa yerine geçer. */
    void put(String id, byte[] sealed);

    Optional<byte[]> get(String id);

    /** Yoksa bir şey yapmaz. */
    void delete(String id);
}
