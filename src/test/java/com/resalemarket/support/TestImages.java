package com.resalemarket.support;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import javax.imageio.ImageIO;

/** Small, valid images for upload tests. JPEG and PNG are real files made by the JDK; the WebP has a real header (that is all the server reads). */
public final class TestImages {

    private TestImages() {
    }

    public static byte[] jpeg(int width, int height) {
        return encode(width, height, "jpg", BufferedImage.TYPE_INT_RGB);
    }

    public static byte[] png(int width, int height) {
        return encode(width, height, "png", BufferedImage.TYPE_INT_ARGB);
    }

    /**
     * The JDK's JPEG with what a phone adds: an EXIF block with an orientation and a GPS position (the text {@code GPS-MARKER} stands for the
     * coordinates, so a test can look for it), an XMP packet and a comment, placed right after the JFIF header.
     */
    public static byte[] jpegWithLocation(int width, int height, int orientation) {
        byte[] base = jpeg(width, height);
        int firstSegmentEnd = 2 + 2 + (((base[4] & 0xFF) << 8) | (base[5] & 0xFF));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(base, 0, firstSegmentEnd);
        byte[] tiff = ("MM\0*\0\0\0\10\0\1\1\22\0\3\0\0\0\1\0" + (char) orientation + "\0\0\0\0\0\0GPS-MARKER lat 27.7172 N lon 85.3240 E")
                .getBytes(StandardCharsets.ISO_8859_1);
        appSegment(out, 0xE1, concat("Exif\0\0".getBytes(StandardCharsets.ISO_8859_1), tiff));
        appSegment(out, 0xE1, "http://ns.adobe.com/xap/1.0/\0XMP-MARKER".getBytes(StandardCharsets.ISO_8859_1));
        appSegment(out, 0xFE, "COMMENT-MARKER".getBytes(StandardCharsets.ISO_8859_1));
        out.write(base, firstSegmentEnd, base.length - firstSegmentEnd);
        return out.toByteArray();
    }

    /**
     * A JPEG whose header is readable (so a quick look accepts it) but whose structure stops before the picture data: a file that cannot be cleaned
     * and so cannot be stored.
     */
    public static byte[] jpegCutShort() {
        return new byte[] {
            (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xC0, 0x00, 0x11, 0x08, 0x00, 0x1E, 0x00, 0x28, 0x03, 0x01, 0x22, 0x00, 0x02, 0x11, 0x01, 0x03, 0x11, 0x01
        };
    }

    private static void appSegment(ByteArrayOutputStream out, int marker, byte[] payload) {
        out.write(0xFF);
        out.write(marker);
        out.write((payload.length + 2) >> 8);
        out.write((payload.length + 2) & 0xFF);
        out.writeBytes(payload);
    }

    private static byte[] concat(byte[] first, byte[] second) {
        byte[] all = new byte[first.length + second.length];
        System.arraycopy(first, 0, all, 0, first.length);
        System.arraycopy(second, 0, all, first.length, second.length);
        return all;
    }

    /** A lossless WebP ("VP8L") header for the given size followed by padding: recognisable by content, not decodable. */
    public static byte[] webp(int width, int height) {
        int w = width - 1;
        int h = height - 1;
        byte[] payload = new byte[10];
        payload[0] = 0x2F;
        payload[1] = (byte) (w & 0xFF);
        payload[2] = (byte) (((w >> 8) & 0x3F) | ((h & 0x03) << 6));
        payload[3] = (byte) ((h >> 2) & 0xFF);
        payload[4] = (byte) ((h >> 10) & 0x0F);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes("RIFF".getBytes(StandardCharsets.US_ASCII));
        out.writeBytes(littleEndian(4 + 8 + payload.length));
        out.writeBytes("WEBP".getBytes(StandardCharsets.US_ASCII));
        out.writeBytes("VP8L".getBytes(StandardCharsets.US_ASCII));
        out.writeBytes(littleEndian(payload.length));
        out.writeBytes(payload);
        return out.toByteArray();
    }

    private static byte[] encode(int width, int height, String format, int type) {
        BufferedImage image = new BufferedImage(width, height, type);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            if (!ImageIO.write(image, format, out)) {
                throw new IllegalStateException("No writer for " + format);
            }
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        return out.toByteArray();
    }

    private static byte[] littleEndian(int value) {
        return new byte[] {(byte) value, (byte) (value >> 8), (byte) (value >> 16), (byte) (value >> 24)};
    }
}
