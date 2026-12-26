package org.bakimgunlugu;

import java.time.Instant;

/** Bir üreticinin dosya biçimi. */
interface ImportFormat {
    boolean recognizes(CsvTable table);

    /** order: gün ve ayın sırası; dosyadan anlaşılamıyorsa kişi seçer, seçmediyse null. */
    ImportFile read(CsvTable table, ImportDates.Order order, Instant now);
}
