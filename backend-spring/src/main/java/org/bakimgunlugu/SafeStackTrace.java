package org.bakimgunlugu;

import java.io.IOException;
import java.util.Collections;
import java.util.IdentityHashMap;
import org.springframework.boot.logging.StackTracePrinter;

/** Hatanın türünü ve yerini yazar, iletisini yazmaz: ileti kaydın içeriğini, bir adresi veya giriş bilgisini taşıyabilir. */
class SafeStackTrace implements StackTracePrinter {
    private static final int FRAMES = 30;

    @Override
    public void printStackTrace(Throwable error, Appendable out) throws IOException {
        var seen = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
        for (var e = error; e != null && seen.add(e); e = e.getCause()) {
            out.append(e == error ? "" : "Caused by: ").append(e.getClass().getName()).append('\n');
            var trace = e.getStackTrace();
            for (var i = 0; i < Math.min(FRAMES, trace.length); i++) out.append("\tat ").append(trace[i].toString()).append('\n');
        }
    }
}
