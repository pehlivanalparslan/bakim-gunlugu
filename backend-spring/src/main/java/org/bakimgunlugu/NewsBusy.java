package org.bakimgunlugu;

import java.io.IOException;

/** Kaynak çok sık istek aldığını bildirdi. Hemen yeniden denenmez, uzun ara verilir. */
class NewsBusy extends IOException {
    NewsBusy(String message) {
        super(message);
    }
}
