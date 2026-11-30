package com.resalemarket.common.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.resalemarket.support.TestImages;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/** What a photo may keep and what it may not, using real files from the JDK's encoders with the metadata of a phone put in. */
class ImageSanitizerTest {

    private static final byte[] EOI = {(byte) 0xFF, (byte) 0xD9};

    // ----------------------------------------------------------------------------------------------- JPEG helpers

    private static byte[] segment(int marker, byte[] payload) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0xFF);
        out.write(marker);
        out.write((payload.length + 2) >> 8);
        out.write((payload.length + 2) & 0xFF);
        out.writeBytes(payload);
        return out.toByteArray();
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.ISO_8859_1);
    }

    private static byte[] join(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            out.writeBytes(part);
        }
        return out.toByteArray();
    }

    /** An EXIF block as a phone writes it: the orientation, a pointer to a GPS directory, and a recognisable position. */
    private static byte[] exif(boolean littleEndian, int orientation) {
        ByteArrayOutputStream tiff = new ByteArrayOutputStream();
        tiff.writeBytes(ascii(littleEndian ? "II" : "MM"));
        tiff.writeBytes(u16(42, littleEndian));
        tiff.writeBytes(u32(8, littleEndian));
        tiff.writeBytes(u16(2, littleEndian));                                    // two entries in the first directory
        tiff.writeBytes(u16(0x0112, littleEndian));
        tiff.writeBytes(u16(3, littleEndian));
        tiff.writeBytes(u32(1, littleEndian));
        tiff.writeBytes(u16(orientation, littleEndian));
        tiff.writeBytes(u16(0, littleEndian));
        tiff.writeBytes(u16(0x8825, littleEndian));                               // GPS info pointer
        tiff.writeBytes(u16(4, littleEndian));
        tiff.writeBytes(u32(1, littleEndian));
        tiff.writeBytes(u32(38, littleEndian));
        tiff.writeBytes(u32(0, littleEndian));                                    // no next directory
        tiff.writeBytes(ascii("GPS-MARKER lat 27.7172 N lon 85.3240 E"));
        return join(ascii("Exif\0\0"), tiff.toByteArray());
    }

    private static byte[] u16(int value, boolean littleEndian) {
        return littleEndian ? new byte[] {(byte) value, (byte) (value >> 8)} : new byte[] {(byte) (value >> 8), (byte) value};
    }

    private static byte[] u32(long value, boolean littleEndian) {
        byte[] big = {(byte) (value >> 24), (byte) (value >> 16), (byte) (value >> 8), (byte) value};
        return littleEndian ? new byte[] {big[3], big[2], big[1], big[0]} : big;
    }

    /** The JDK's JPEG with extra segments inserted right after its first segment (the JFIF header), and optionally trailing bytes. */
    private static byte[] jpegWith(byte[] extraSegments, byte[] trailer) {
        byte[] base = TestImages.jpeg(40, 30);
        int firstSegmentEnd = 2 + 2 + (((base[4] & 0xFF) << 8) | (base[5] & 0xFF));   // SOI + APP0 (JFIF)
        return join(java.util.Arrays.copyOfRange(base, 0, firstSegmentEnd), extraSegments, java.util.Arrays.copyOfRange(base, firstSegmentEnd, base.length), trailer);
    }

    /** The markers of a JPEG, in order, up to and including the scan. */
    private static List<Integer> jpegMarkers(byte[] d) {
        List<Integer> markers = new ArrayList<>();
        int i = 2;
        while (i + 3 < d.length) {
            int marker = d[i + 1] & 0xFF;
            markers.add(marker);
            if (marker == 0xDA) {
                break;
            }
            i += 2 + (((d[i + 2] & 0xFF) << 8) | (d[i + 3] & 0xFF));
        }
        return markers;
    }

    private static boolean contains(byte[] haystack, String text) {
        return new String(haystack, StandardCharsets.ISO_8859_1).contains(text);
    }

    private static BufferedImage decode(byte[] image) throws IOException {
        return ImageIO.read(new ByteArrayInputStream(image));
    }

    // ------------------------------------------------------------------------------------------------------ JPEG

    @Test
    void aPhotoLosesItsPositionItsXmpItsCaptionAndItsComments() throws Exception {
        byte[] photo = jpegWith(join(
                segment(0xE1, exif(false, 1)),
                segment(0xE1, join(ascii("http://ns.adobe.com/xap/1.0/\0"), ascii("XMP-MARKER <x:xmpmeta>owner</x:xmpmeta>"))),
                segment(0xED, join(ascii("Photoshop 3.0\0"), ascii("IPTC-MARKER caption"))),
                segment(0xFE, ascii("COMMENT-MARKER taken at home")),
                segment(0xEB, ascii("VENDOR-MARKER"))), ascii("TRAILER-MARKER GPS"));

        byte[] clean = ImageSanitizer.stripMetadata(photo, ImageType.JPEG);

        for (String marker : List.of("GPS-MARKER", "XMP-MARKER", "IPTC-MARKER", "COMMENT-MARKER", "VENDOR-MARKER", "TRAILER-MARKER")) {
            assertThat(contains(photo, marker)).as("the input has " + marker).isTrue();
            assertThat(contains(clean, marker)).as("the output has " + marker).isFalse();
        }
        assertThat(contains(clean, "Exif")).isFalse();
    }

    @Test
    void theCleanPhotoIsTheSamePictureAndStillOpens() throws Exception {
        byte[] photo = jpegWith(segment(0xE1, exif(false, 1)), new byte[0]);

        byte[] clean = ImageSanitizer.stripMetadata(photo, ImageType.JPEG);

        BufferedImage picture = decode(clean);
        assertThat(picture.getWidth()).isEqualTo(40);
        assertThat(picture.getHeight()).isEqualTo(30);
        assertThat(ImageInspector.inspect(clean)).isEqualTo(new InspectedImage(ImageType.JPEG, 40, 30));
        assertThat(clean).startsWith((byte) 0xFF, (byte) 0xD8).endsWith(EOI);
        assertThat(clean.length).isLessThan(photo.length);
    }

    @Test
    void theOrientationSurvivesAsAnExifBlockWithNothingElseInItWhateverTheByteOrder() throws Exception {
        for (boolean littleEndian : new boolean[] {false, true}) {
            byte[] photo = jpegWith(segment(0xE1, exif(littleEndian, 6)), new byte[0]);

            byte[] clean = ImageSanitizer.stripMetadata(photo, ImageType.JPEG);

            assertThat(jpegMarkers(clean)).containsOnlyOnce(0xE1);
            int app1 = indexOf(clean, new byte[] {(byte) 0xFF, (byte) 0xE1});
            int length = ((clean[app1 + 2] & 0xFF) << 8) | (clean[app1 + 3] & 0xFF);
            assertThat(length).as("a block that holds one value").isEqualTo(34);
            assertThat(new String(clean, app1 + 4, 4, StandardCharsets.ISO_8859_1)).isEqualTo("Exif");
            int orientationValue = clean[app1 + 4 + 6 + 8 + 2 + 8 + 1] & 0xFF;    // header, directory count, the entry's tag, type and count
            assertThat(orientationValue).isEqualTo(6);
            assertThat(contains(clean, "GPS")).isFalse();
            assertThat(decode(clean).getWidth()).isEqualTo(40);
        }
    }

    @Test
    void anUprightOrMissingOrientationLeavesNoExifBlockAtAll() throws Exception {
        byte[] upright = ImageSanitizer.stripMetadata(jpegWith(segment(0xE1, exif(false, 1)), new byte[0]), ImageType.JPEG);
        byte[] none = ImageSanitizer.stripMetadata(TestImages.jpeg(40, 30), ImageType.JPEG);

        assertThat(jpegMarkers(upright)).doesNotContain(0xE1);
        assertThat(jpegMarkers(none)).doesNotContain(0xE1);
    }

    @Test
    void anExifBlockThatCannotBeReadIsDroppedWithoutGuessing() throws Exception {
        byte[] truncated = join(ascii("Exif\0\0"), ascii("MM"), u16(42, false), u32(8, false), u16(5, false));   // promises five entries, has none
        byte[] wrongMagic = join(ascii("Exif\0\0"), ascii("MM"), u16(43, false), u32(8, false), u16(0, false));
        byte[] notTiff = join(ascii("Exif\0\0"), ascii("garbage that is not a TIFF header"));

        for (byte[] block : List.of(truncated, wrongMagic, notTiff)) {
            byte[] clean = ImageSanitizer.stripMetadata(jpegWith(segment(0xE1, block), new byte[0]), ImageType.JPEG);

            assertThat(jpegMarkers(clean)).doesNotContain(0xE1);
            assertThat(decode(clean).getHeight()).isEqualTo(30);
        }
    }

    @Test
    void anOrientationOutsideTheValidRangeIsNotCarriedOver() throws Exception {
        byte[] clean = ImageSanitizer.stripMetadata(jpegWith(segment(0xE1, exif(false, 9)), new byte[0]), ImageType.JPEG);

        assertThat(jpegMarkers(clean)).doesNotContain(0xE1);
    }

    @Test
    void theColourProfileAndTheJfifHeaderStayAndTheJfifHeaderStaysFirst() throws Exception {
        byte[] profile = join(ascii("ICC_PROFILE\0"), new byte[] {1, 1}, ascii("ICC-MARKER"));
        byte[] photo = jpegWith(join(segment(0xE1, exif(false, 3)), segment(0xE2, profile), segment(0xEE, ascii("Adobe\0\1\0\0\0\0\1"))), new byte[0]);

        byte[] clean = ImageSanitizer.stripMetadata(photo, ImageType.JPEG);

        assertThat(contains(clean, "ICC-MARKER")).isTrue();
        List<Integer> markers = jpegMarkers(clean);
        assertThat(markers.getFirst()).isEqualTo(0xE0);
        assertThat(markers).contains(0xE2, 0xEE, 0xDB, 0xC0, 0xC4, 0xDA);
    }

    @Test
    void anApplicationSegmentOfAnotherKindIsNotMistakenForTheColourProfile() throws Exception {
        byte[] photo = jpegWith(segment(0xE2, ascii("MPF\0 multi-picture MPF-MARKER")), new byte[0]);

        byte[] clean = ImageSanitizer.stripMetadata(photo, ImageType.JPEG);

        assertThat(contains(clean, "MPF-MARKER")).isFalse();
    }

    @Test
    void everythingAfterTheEndOfTheImageIsCut() throws Exception {
        byte[] photo = jpegWith(new byte[0], join(ascii("second picture"), new byte[] {(byte) 0xFF, (byte) 0xD8}, ascii("more")));

        byte[] clean = ImageSanitizer.stripMetadata(photo, ImageType.JPEG);

        assertThat(clean).endsWith(EOI);
        assertThat(contains(clean, "second picture")).isFalse();
        assertThat(clean.length).isEqualTo(TestImages.jpeg(40, 30).length);
    }

    @Test
    void aPictureWithoutAnEndMarkerIsKeptToItsLastByte() throws Exception {
        byte[] whole = TestImages.jpeg(40, 30);
        byte[] cut = java.util.Arrays.copyOfRange(whole, 0, whole.length - 2);

        byte[] clean = ImageSanitizer.stripMetadata(cut, ImageType.JPEG);

        assertThat(clean.length).isEqualTo(cut.length);
    }

    @Test
    void aFileWhoseSegmentsCannotBeFollowedIsRefusedNotStored() {
        byte[] noMarker = join(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x04, 'J', 'F'}, new byte[] {0x00, 0x01, 0x02});
        byte[] lengthPastTheEnd = join(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE1, (byte) 0xFF, (byte) 0xF0}, ascii("short"));
        byte[] endBeforeAnyPicture = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xD9};

        for (byte[] broken : List.of(noMarker, lengthPastTheEnd, endBeforeAnyPicture)) {
            assertThatThrownBy(() -> ImageSanitizer.stripMetadata(broken, ImageType.JPEG)).isInstanceOf(InvalidImageException.class);
        }
    }

    // -------------------------------------------------------------------------------------------------------- PNG

    private static byte[] chunk(String name, byte[] payload) {
        CRC32 crc = new CRC32();
        crc.update(ascii(name));
        crc.update(payload);
        return join(u32(payload.length, false), ascii(name), payload, u32(crc.getValue(), false));
    }

    /** The JDK's PNG with extra chunks inserted right after the header chunk, and optionally trailing bytes. */
    private static byte[] pngWith(byte[] extraChunks, byte[] trailer) {
        byte[] base = TestImages.png(30, 20);
        int afterHeader = 8 + 12 + 13;
        return join(java.util.Arrays.copyOfRange(base, 0, afterHeader), extraChunks, java.util.Arrays.copyOfRange(base, afterHeader, base.length), trailer);
    }

    private static List<String> pngChunks(byte[] d) {
        List<String> names = new ArrayList<>();
        int i = 8;
        while (i + 8 <= d.length) {
            long length = ((long) (d[i] & 0xFF) << 24) | ((d[i + 1] & 0xFF) << 16) | ((d[i + 2] & 0xFF) << 8) | (d[i + 3] & 0xFF);
            names.add(new String(d, i + 4, 4, StandardCharsets.ISO_8859_1));
            i += 12 + (int) length;
        }
        return names;
    }

    @Test
    void aPngLosesItsTextItsTimeItsExifAndWhatItDoesNotKnow() throws Exception {
        byte[] picture = pngWith(join(
                chunk("tEXt", ascii("Author\0TEXT-MARKER")),
                chunk("zTXt", ascii("Comment\0\0ZTXT-MARKER")),
                chunk("iTXt", ascii("XML:com.adobe.xmp\0\0\0\0\0ITXT-MARKER")),
                chunk("tIME", new byte[] {7, (byte) 0xEA, 11, 30, 9, 15, 0}),
                chunk("eXIf", ascii("MM\0*EXIF-MARKER GPS")),
                chunk("prVt", ascii("PRIVATE-MARKER")),
                chunk("pHYs", new byte[] {0, 0, 0x0B, 0x13, 0, 0, 0x0B, 0x13, 1}),
                chunk("gAMA", new byte[] {0, 1, (byte) 0x86, (byte) 0xA0})), ascii("TRAILER-MARKER"));

        byte[] clean = ImageSanitizer.stripMetadata(picture, ImageType.PNG);

        for (String marker : List.of("TEXT-MARKER", "ZTXT-MARKER", "ITXT-MARKER", "EXIF-MARKER", "PRIVATE-MARKER", "TRAILER-MARKER")) {
            assertThat(contains(picture, marker)).as("the input has " + marker).isTrue();
            assertThat(contains(clean, marker)).as("the output has " + marker).isFalse();
        }
        List<String> chunks = pngChunks(clean);
        assertThat(chunks).doesNotContain("tEXt", "zTXt", "iTXt", "tIME", "eXIf", "prVt");
        assertThat(chunks).contains("IHDR", "pHYs", "gAMA", "IDAT").endsWith("IEND");
    }

    @Test
    void theCleanPngIsTheSamePictureAndStillOpens() throws Exception {
        byte[] clean = ImageSanitizer.stripMetadata(pngWith(chunk("tEXt", ascii("Author\0someone")), new byte[0]), ImageType.PNG);

        BufferedImage picture = decode(clean);
        assertThat(picture.getWidth()).isEqualTo(30);
        assertThat(picture.getHeight()).isEqualTo(20);
        assertThat(ImageInspector.inspect(clean)).isEqualTo(new InspectedImage(ImageType.PNG, 30, 20));
    }

    @Test
    void aCriticalChunkIsNeverDroppedEvenIfUnknown() throws Exception {
        byte[] clean = ImageSanitizer.stripMetadata(pngWith(chunk("XyZc", ascii("needed to show it")), new byte[0]), ImageType.PNG);

        assertThat(pngChunks(clean)).contains("XyZc");
    }

    @Test
    void aPngWithoutAnEndChunkOrWithAChunkPastTheEndIsRefused() {
        byte[] whole = TestImages.png(30, 20);
        byte[] noEnd = java.util.Arrays.copyOfRange(whole, 0, whole.length - 12);
        byte[] pastTheEnd = join(java.util.Arrays.copyOfRange(whole, 0, 8 + 25), u32(5000, false), ascii("IDAT"), ascii("short"));

        assertThatThrownBy(() -> ImageSanitizer.stripMetadata(noEnd, ImageType.PNG)).isInstanceOf(InvalidImageException.class);
        assertThatThrownBy(() -> ImageSanitizer.stripMetadata(pastTheEnd, ImageType.PNG)).isInstanceOf(InvalidImageException.class);
    }

    // ------------------------------------------------------------------------------------------------------ WebP

    private static byte[] riffChunk(String name, byte[] payload) {
        byte[] padded = payload.length % 2 == 0 ? payload : join(payload, new byte[1]);
        return join(ascii(name), u32(payload.length, true), padded);
    }

    private static byte[] riff(byte[]... chunks) {
        byte[] body = join(chunks);
        return join(ascii("RIFF"), u32(4 + body.length, true), ascii("WEBP"), body);
    }

    /** A VP8X header for a 40 by 30 canvas with the given flags. */
    private static byte[] vp8x(int flags) {
        return riffChunk("VP8X", new byte[] {(byte) flags, 0, 0, 0, 39, 0, 0, 29, 0, 0});
    }

    private static byte[] vp8l() {
        byte[] simple = TestImages.webp(40, 30);
        return java.util.Arrays.copyOfRange(simple, 12, simple.length);       // the VP8L chunk of the simple file
    }

    private static List<String> riffChunks(byte[] d) {
        List<String> names = new ArrayList<>();
        int i = 12;
        while (i + 8 <= d.length) {
            names.add(new String(d, i, 4, StandardCharsets.US_ASCII));
            long size = ((long) (d[i + 7] & 0xFF) << 24) | ((d[i + 6] & 0xFF) << 16) | ((d[i + 5] & 0xFF) << 8) | (d[i + 4] & 0xFF);
            i += 8 + (int) size + (int) (size & 1);
        }
        return names;
    }

    @Test
    void aWebpLosesItsExifAndXmpAndItsHeaderStopsPromisingThem() throws Exception {
        int icc = 0x20;
        int alpha = 0x10;
        byte[] picture = join(riff(
                vp8x(icc | alpha | 0x08 | 0x04),
                riffChunk("ICCP", ascii("ICC-MARKER odd")),
                vp8l(),
                riffChunk("EXIF", ascii("EXIF-MARKER GPS")),
                riffChunk("XMP ", ascii("XMP-MARKER"))), ascii("TRAILER-MARKER"));

        byte[] clean = ImageSanitizer.stripMetadata(picture, ImageType.WEBP);

        assertThat(contains(clean, "EXIF-MARKER")).isFalse();
        assertThat(contains(clean, "XMP-MARKER")).isFalse();
        assertThat(contains(clean, "TRAILER-MARKER")).isFalse();
        assertThat(contains(clean, "ICC-MARKER")).isTrue();
        assertThat(riffChunks(clean)).containsExactly("VP8X", "ICCP", "VP8L");
        assertThat(clean[20]).as("the VP8X flags").isEqualTo((byte) (icc | alpha));
        long declared = ((long) (clean[7] & 0xFF) << 24) | ((clean[6] & 0xFF) << 16) | ((clean[5] & 0xFF) << 8) | (clean[4] & 0xFF);
        assertThat(declared + 8).as("the container's own size").isEqualTo(clean.length);
        assertThat(ImageInspector.inspect(clean)).isEqualTo(new InspectedImage(ImageType.WEBP, 40, 30));
    }

    @Test
    void aSimpleWebpWithNothingToRemoveComesOutTheSame() throws Exception {
        byte[] simple = TestImages.webp(40, 30);

        assertThat(ImageSanitizer.stripMetadata(simple, ImageType.WEBP)).isEqualTo(simple);
    }

    @Test
    void aWebpWhoseChunkRunsPastItsContainerIsRefused() {
        byte[] broken = riff(vp8x(0), join(ascii("VP8L"), u32(5000, true), ascii("short")));

        assertThatThrownBy(() -> ImageSanitizer.stripMetadata(broken, ImageType.WEBP)).isInstanceOf(InvalidImageException.class);
    }

    private static int indexOf(byte[] haystack, byte[] needle) {
        outer:
        for (int i = 0; i + needle.length <= haystack.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }
}
