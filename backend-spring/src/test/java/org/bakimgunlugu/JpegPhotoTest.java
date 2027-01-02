package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/** Fotoğraftaki konum ve cihaz bilgisi saklanmaz; görüntü aynı kalır. */
class JpegPhotoTest {
    /** Gerçek, küçük bir JPEG; arındırılacak bir şeyi yoktur. */
    static final byte[] PLAIN = jpeg();

    private static byte[] jpeg() {
        try {
            var image = new BufferedImage(40, 30, BufferedImage.TYPE_INT_RGB);
            for (var x = 0; x < 40; x++) for (var y = 0; y < 30; y++) image.setRGB(x, y, x * 6 << 16 | y * 8 << 8 | (x * y) % 256);
            var out = new ByteArrayOutputStream();
            ImageIO.write(image, "jpeg", out);
            return out.toByteArray();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] join(byte[]... parts) {
        var out = new ByteArrayOutputStream();
        for (var p : parts) out.writeBytes(p);
        return out.toByteArray();
    }

    private static byte[] segment(int marker, String text) {
        var bytes = text.getBytes(StandardCharsets.ISO_8859_1);
        return join(new byte[] {(byte) 0xff, (byte) marker, (byte) (bytes.length + 2 >> 8), (byte) (bytes.length + 2)}, bytes);
    }

    @Test
    void removesEverythingButTheImage() throws Exception {
        var start = Arrays.copyOf(PLAIN, 2);
        var rest = Arrays.copyOfRange(PLAIN, 2, PLAIN.length);
        var dirty = join(start, segment(0xe1, "Exif\0\0GPS 41.0082 28.9784"), segment(0xe1, "http://ns.adobe.com/xap/1.0/ telefon"), segment(0xed, "Photoshop 3.0"),
                segment(0xfe, "yorum"), segment(0xe2, "MPF\0ikinci resim"), rest, "FF sonrası video".getBytes(StandardCharsets.UTF_8));
        var clean = JpegPhoto.clean(dirty).orElseThrow();
        assertArrayEquals(PLAIN, clean);
        assertEquals(40, ImageIO.read(new ByteArrayInputStream(clean)).getWidth());
        assertFalse(new String(clean, StandardCharsets.ISO_8859_1).contains("41.0082"));
    }

    @Test
    void keepsColorProfile() {
        var profile = segment(0xe2, "ICC_PROFILE\0\1\1renk");
        var with = join(Arrays.copyOf(PLAIN, 2), profile, Arrays.copyOfRange(PLAIN, 2, PLAIN.length));
        assertArrayEquals(with, JpegPhoto.clean(with).orElseThrow());
    }

    @Test
    void refusesBrokenFiles() {
        assertTrue(JpegPhoto.clean(new byte[0]).isEmpty());
        assertTrue(JpegPhoto.clean("%PDF-1.4".getBytes(StandardCharsets.US_ASCII)).isEmpty());
        assertTrue(JpegPhoto.clean(new byte[] {(byte) 0xff, (byte) 0xd8, (byte) 0xff, 0}).isEmpty());
        assertTrue(JpegPhoto.clean(new byte[] {(byte) 0xff, (byte) 0xd8, (byte) 0xff, (byte) 0xd9}).isEmpty());
        for (var length = 0; length < PLAIN.length; length++) assertTrue(JpegPhoto.clean(Arrays.copyOf(PLAIN, length)).isEmpty(), "Yarım dosya: " + length);
    }
}
