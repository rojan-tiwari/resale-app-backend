package com.resalemarket.common.storage;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/**
 * Removes what a photo says about the person who took it. A phone writes the GPS position, the time, the device and sometimes the owner's
 * name into the file, and a seller who photographs an item at home would publish where they live. The picture itself is <b>not decoded or
 * re-encoded</b>: the file is rewritten segment by segment (the same reasoning as {@link ImageInspector}: nothing here can be made to cost
 * a lot by a small file, and nothing is lost to a second round of compression), and anything that is not on the allow-list is left out.
 *
 * <ul>
 *   <li><b>JPEG:</b> keeps the segments that describe the picture (tables, frame, scan, the JFIF header, an embedded colour profile,
 *       Adobe's colour transform) and drops every other application segment (EXIF, XMP, IPTC, vendor notes) and every comment. The one fact
 *       worth keeping from the EXIF block is the <b>orientation</b> (without it a phone photo turns sideways), which is written back as a
 *       minimal EXIF block of its own that holds nothing else. Everything after the end-of-image marker (a second picture, a trailer) is cut.</li>
 *   <li><b>PNG:</b> keeps the critical chunks and the ancillary chunks that describe the picture (colour, gamma, size in print, transparency,
 *       animation), and drops text chunks, the modification time, EXIF and anything unknown. Everything after the end chunk is cut.</li>
 *   <li><b>WebP:</b> drops the EXIF and XMP chunks, clears their flags in the extended header, and fixes the size of the container.</li>
 * </ul>
 *
 * A file whose structure cannot be followed is refused, never stored as it is: a file that cannot be cleaned is not published.
 */
public final class ImageSanitizer {

    private static final String DAMAGED = "looks damaged and could not be read.";

    /** Ancillary PNG chunks that describe how to show the picture; every other ancillary chunk (text, time, EXIF, vendor data) is dropped. */
    private static final Set<String> PNG_KEPT_ANCILLARY = Set.of(
            "iCCP", "sRGB", "gAMA", "cHRM", "sBIT", "pHYs", "bKGD", "tRNS", "hIST", "sPLT", "acTL", "fcTL", "fdAT", "cICP", "mDCV", "cLLI");

    private static final int WEBP_FLAG_EXIF = 0x08;
    private static final int WEBP_FLAG_XMP = 0x04;

    private ImageSanitizer() {
    }

    /**
     * The same picture without its metadata.
     *
     * @param data a file that {@link ImageInspector#inspect} accepted, of the type it found
     * @throws InvalidImageException if the structure of the file cannot be followed, or the result is not the picture that went in
     */
    public static byte[] stripMetadata(byte[] data, ImageType type) throws InvalidImageException {
        byte[] clean = switch (type) {
            case JPEG -> jpeg(data);
            case PNG -> png(data);
            case WEBP -> webp(data);
        };
        InspectedImage before = ImageInspector.inspect(data);
        InspectedImage after = ImageInspector.inspect(clean);
        if (before.type() != after.type() || before.width() != after.width() || before.height() != after.height()) {
            throw new InvalidImageException(DAMAGED);
        }
        return clean;
    }

    // ----------------------------------------------------------------------------------------------------- JPEG

    private static byte[] jpeg(byte[] d) throws InvalidImageException {
        ByteArrayOutputStream rest = new ByteArrayOutputStream(d.length);   // the kept segments after the JFIF header
        byte[] jfif = null;
        int orientation = 1;
        int i = 2;
        while (true) {
            if (i >= d.length || u8(d, i) != 0xFF) {
                throw new InvalidImageException(DAMAGED);
            }
            while (i < d.length && u8(d, i) == 0xFF) {
                i++;                                               // fill bytes may repeat the 0xFF
            }
            if (i >= d.length) {
                throw new InvalidImageException(DAMAGED);
            }
            int marker = u8(d, i++);
            if (marker == 0xD9 || marker == 0xD8) {
                throw new InvalidImageException(DAMAGED);          // no picture data before the end, or a second start
            }
            if (marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7)) {
                rest.write(0xFF);
                rest.write(marker);                                // standalone markers have no length
                continue;
            }
            if (i + 2 > d.length) {
                throw new InvalidImageException(DAMAGED);
            }
            int length = u16be(d, i);
            int end = i + length;
            if (length < 2 || end > d.length) {
                throw new InvalidImageException(DAMAGED);
            }
            int payload = i + 2;
            if (marker == 0xDA) {
                return assemble(d, jfif, orientation, rest, i, end);   // the scan: everything from here to the end of the image is kept
            }
            if (marker == 0xE1 && startsWith(d, payload, end, "Exif\0\0")) {
                int found = orientationOf(d, payload + 6, end);   // the block itself is dropped; only this one fact is kept
                if (found > 1) {
                    orientation = found;
                }
            } else if (keepsJpegSegment(d, marker, payload, end)) {
                byte[] segment = segment(d, marker, i, end);
                if (marker == 0xE0 && jfif == null && rest.size() == 0) {
                    jfif = segment;                                // the JFIF header stays first
                } else {
                    rest.writeBytes(segment);
                }
            }
            i = end;
        }
    }

    /** The picture-describing segments are kept; every application segment that is not one of the three below, and every comment, is dropped. */
    private static boolean keepsJpegSegment(byte[] d, int marker, int payload, int end) {
        if (marker == 0xFE || (marker >= 0xE1 && marker <= 0xEF)) {
            return (marker == 0xE2 && startsWith(d, payload, end, "ICC_PROFILE\0")) || (marker == 0xEE && startsWith(d, payload, end, "Adobe"));
        }
        return true;                                               // APP0 (JFIF), tables, frame headers, restart interval, ...
    }

    private static byte[] segment(byte[] d, int marker, int lengthAt, int end) {
        byte[] segment = new byte[2 + end - lengthAt];
        segment[0] = (byte) 0xFF;
        segment[1] = (byte) marker;
        System.arraycopy(d, lengthAt, segment, 2, end - lengthAt);
        return segment;
    }

    /** SOI, the JFIF header, the orientation (when it is not the upright 1), the other kept segments, then the scan and the data up to the end of the image. */
    private static byte[] assemble(byte[] d, byte[] jfif, int orientation, ByteArrayOutputStream rest, int scanLengthAt, int scanHeaderEnd)
            throws InvalidImageException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(d.length);
        out.write(0xFF);
        out.write(0xD8);
        if (jfif != null) {
            out.writeBytes(jfif);
        }
        if (orientation >= 2 && orientation <= 8) {
            out.writeBytes(orientationSegment(orientation));
        }
        out.writeBytes(rest.toByteArray());
        out.write(0xFF);
        out.write(0xDA);
        out.write(d, scanLengthAt, scanHeaderEnd - scanLengthAt);
        int i = scanHeaderEnd;
        int stop = d.length;
        for (int j = i; j + 1 < d.length; j++) {
            if (u8(d, j) == 0xFF && u8(d, j + 1) == 0xD9) {
                stop = j + 2;                                      // nothing after the end-of-image marker is kept
                break;
            }
        }
        out.write(d, i, stop - i);
        return out.toByteArray();
    }

    /** An APP1 segment holding an EXIF block with one entry, the orientation, and nothing else. */
    private static byte[] orientationSegment(int orientation) {
        return new byte[] {
            (byte) 0xFF, (byte) 0xE1, 0x00, 0x22,                  // APP1, length 34
            'E', 'x', 'i', 'f', 0x00, 0x00,
            'M', 'M', 0x00, 0x2A, 0x00, 0x00, 0x00, 0x08,          // big-endian TIFF header, first directory at offset 8
            0x00, 0x01,                                            // one entry
            0x01, 0x12, 0x00, 0x03, 0x00, 0x00, 0x00, 0x01,        // tag 0x0112 (orientation), type SHORT, count 1
            0x00, (byte) orientation, 0x00, 0x00,                  // the value
            0x00, 0x00, 0x00, 0x00                                 // no next directory
        };
    }

    /** The orientation (2 to 8) in an EXIF block's first directory, or 1 when there is none or the block cannot be read: nothing is guessed. */
    private static int orientationOf(byte[] d, int tiff, int end) {
        if (end - tiff < 8) {
            return 1;
        }
        boolean little = d[tiff] == 'I' && d[tiff + 1] == 'I';
        boolean big = d[tiff] == 'M' && d[tiff + 1] == 'M';
        if ((!little && !big) || u16(d, tiff + 2, little) != 42) {
            return 1;
        }
        long directory = u32(d, tiff + 4, little);
        if (directory < 8 || tiff + directory + 2 > end) {
            return 1;
        }
        int entries = u16(d, (int) (tiff + directory), little);
        for (int k = 0; k < entries && k < 256; k++) {
            int entry = (int) (tiff + directory + 2 + 12L * k);
            if (entry + 12 > end) {
                return 1;
            }
            if (u16(d, entry, little) == 0x0112) {
                boolean oneShort = u16(d, entry + 2, little) == 3 && u32(d, entry + 4, little) == 1;
                int value = u16(d, entry + 8, little);
                return oneShort && value >= 2 && value <= 8 ? value : 1;
            }
        }
        return 1;
    }

    // ------------------------------------------------------------------------------------------------------ PNG

    private static byte[] png(byte[] d) throws InvalidImageException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(d.length);
        out.write(d, 0, 8);                                        // the signature
        int i = 8;
        boolean ended = false;
        while (!ended && i + 12 <= d.length) {
            long length = u32be(d, i);
            long chunkEnd = i + 12L + length;
            if (chunkEnd > d.length) {
                throw new InvalidImageException(DAMAGED);
            }
            String name = new String(d, i + 4, 4, StandardCharsets.ISO_8859_1);
            boolean critical = Character.isUpperCase(name.charAt(0));
            if (critical || PNG_KEPT_ANCILLARY.contains(name)) {
                out.write(d, i, (int) (chunkEnd - i));
            }
            ended = name.equals("IEND");
            i = (int) chunkEnd;
        }
        if (!ended) {
            throw new InvalidImageException(DAMAGED);
        }
        return out.toByteArray();                                  // anything after IEND is not copied
    }

    // ----------------------------------------------------------------------------------------------------- WebP

    private static byte[] webp(byte[] d) throws InvalidImageException {
        long declared = u32le(d, 4) + 8;
        if (declared > d.length || declared < 12) {
            throw new InvalidImageException(DAMAGED);
        }
        int end = (int) declared;                                  // anything after the declared end is not copied
        ByteArrayOutputStream out = new ByteArrayOutputStream(end);
        out.write(d, 0, 12);
        int i = 12;
        while (i + 8 <= end) {
            String name = new String(d, i, 4, StandardCharsets.US_ASCII);
            long size = u32le(d, i + 4);
            long chunkEnd = i + 8L + size + (size & 1);            // chunks are padded to an even length
            if (i + 8L + size > end) {
                throw new InvalidImageException(DAMAGED);
            }
            int copyEnd = (int) Math.min(chunkEnd, end);
            if (!name.equals("EXIF") && !name.equals("XMP ")) {
                byte[] chunk = java.util.Arrays.copyOfRange(d, i, copyEnd);
                if (name.equals("VP8X") && size >= 1) {
                    chunk[8] = (byte) (chunk[8] & ~(WEBP_FLAG_EXIF | WEBP_FLAG_XMP));   // the header must no longer promise what was removed
                }
                out.writeBytes(chunk);
            }
            i = copyEnd;
        }
        byte[] result = out.toByteArray();
        long riffSize = result.length - 8L;
        result[4] = (byte) riffSize;
        result[5] = (byte) (riffSize >> 8);
        result[6] = (byte) (riffSize >> 16);
        result[7] = (byte) (riffSize >> 24);
        return result;
    }

    // --------------------------------------------------------------------------------------------------- helpers

    private static boolean startsWith(byte[] d, int from, int end, String prefix) {
        if (end - from < prefix.length()) {
            return false;
        }
        for (int k = 0; k < prefix.length(); k++) {
            if (d[from + k] != (byte) prefix.charAt(k)) {
                return false;
            }
        }
        return true;
    }

    private static int u8(byte[] d, int i) {
        return d[i] & 0xFF;
    }

    private static int u16be(byte[] d, int i) {
        return (u8(d, i) << 8) | u8(d, i + 1);
    }

    private static long u32be(byte[] d, int i) {
        return ((long) u8(d, i) << 24) | ((long) u8(d, i + 1) << 16) | ((long) u8(d, i + 2) << 8) | u8(d, i + 3);
    }

    private static long u32le(byte[] d, int i) {
        return ((long) u8(d, i + 3) << 24) | ((long) u8(d, i + 2) << 16) | ((long) u8(d, i + 1) << 8) | u8(d, i);
    }

    private static int u16(byte[] d, int i, boolean little) {
        return little ? (u8(d, i + 1) << 8) | u8(d, i) : (u8(d, i) << 8) | u8(d, i + 1);
    }

    private static long u32(byte[] d, int i, boolean little) {
        return little ? u32le(d, i) : u32be(d, i);
    }
}
