package org.bakimgunlugu;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;

/** JPEG'i görüntüye dokunmadan konum, cihaz ve çekim bilgisinden arındırır. */
final class JpegPhoto {
    private static final byte[] ICC = "ICC_PROFILE\0".getBytes(StandardCharsets.US_ASCII), JFIF = "JFIF\0".getBytes(StandardCharsets.US_ASCII);
    private static final int SOI = 0xd8, EOI = 0xd9, SOS = 0xda, COM = 0xfe;

    private JpegPhoto() {}

    /** Bozuk veya JPEG olmayan içerikte boştur. Görüntüden sonra eklenmiş baytlar da atılır. */
    static Optional<byte[]> clean(byte[] in) {
        if (in.length < 4 || at(in, 0) != 0xff || at(in, 1) != SOI) return Optional.empty();
        var out = new ByteArrayOutputStream(in.length);
        out.write(in, 0, 2);
        var image = false;
        for (var i = 2; i + 1 < in.length; ) {
            if (at(in, i) != 0xff) return Optional.empty();
            var marker = at(in, i + 1);
            // Belirteçten önce dolgu baytı olabilir.
            if (marker == 0xff) {
                i++;
                continue;
            }
            if (marker == EOI) {
                if (!image) return Optional.empty();
                out.write(in, i, 2);
                return Optional.of(out.toByteArray());
            }
            if (marker < 0xc0 || marker >= 0xd0 && marker <= SOI || i + 3 >= in.length) return Optional.empty();
            var length = at(in, i + 2) << 8 | at(in, i + 3);
            var end = i + 2 + length;
            if (length < 2 || end > in.length) return Optional.empty();
            if (marker == SOS) {
                image = true;
                while (end + 1 < in.length && !(at(in, end) == 0xff && ends(at(in, end + 1)))) end++;
            }
            if (kept(in, marker, i + 4, length - 2)) out.write(in, i, end - i);
            i = end;
        }
        return Optional.empty();
    }

    /** Sıkıştırılmış veride FF 00 bir bayttır, FF D0-D7 ise aynı verinin içindeki eşleme noktasıdır. */
    private static boolean ends(int next) {
        return next != 0 && next != 0xff && !(next >= 0xd0 && next <= 0xd7);
    }

    /** Yalnız görüntünün doğru açılması için gerekenler kalır; JFIF küçük resmi de atılır. */
    private static boolean kept(byte[] in, int marker, int from, int length) {
        if (marker == 0xe0) return length == 14 && starts(in, from, JFIF);
        if (marker == 0xe2) return length > ICC.length && starts(in, from, ICC);
        return marker != COM && (marker < 0xe0 || marker > 0xef || marker == 0xee);
    }

    private static boolean starts(byte[] in, int from, byte[] text) {
        return from + text.length <= in.length && Arrays.equals(in, from, from + text.length, text, 0, text.length);
    }

    private static int at(byte[] in, int i) {
        return in[i] & 0xff;
    }
}
