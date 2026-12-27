package dev.froyln.liteoptimizer.boot;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

import javax.imageio.ImageIO;

/**
 * Fast pure-Java decoder for standard non-interlaced 8-bit PNG textures using a pooled
 * {@link Inflater} and scratch buffers, writing directly into a {@code TYPE_INT_ARGB}
 * {@link BufferedImage}. Supports color types 0 (Gray), 2 (RGB), 3 (Indexed), 4 (Gray+Alpha),
 * and 6 (RGBA), {@code tRNS} transparency chunks, and all 5 PNG scanline filters. Falls back
 * seamlessly to {@link ImageIO#read} for non-PNG, interlaced, 1/2/4/16-bit, or unusual files.
 */
public final class FastPngDecoder {
    private static final int MAX_RETAINED_BYTES = 2 * 1024 * 1024;
    private static final long PNG_SIG_HI = 0x89504E470D0A1A0AL;
    private static final int CHUNK_IHDR = 0x49484452;
    private static final int CHUNK_PLTE = 0x504C5445;
    private static final int CHUNK_TRNS = 0x74524E53;
    private static final int CHUNK_GAMA = 0x67414D41;
    private static final int CHUNK_ICCP = 0x69434350;
    private static final int CHUNK_IDAT = 0x49444154;
    private static final int CHUNK_IEND = 0x49454E44;

    private static volatile boolean imageIoCacheDisabled;
    private static final ThreadLocal<Scratch> SCRATCH = new ThreadLocal<Scratch>() {
        @Override
        protected Scratch initialValue() {
            return new Scratch();
        }
    };

    private FastPngDecoder() {
    }

    public static BufferedImage readBufferedImage(InputStream in) throws IOException {
        try {
            Scratch s = SCRATCH.get();
            int len = readAll(in, s);
            BufferedImage fast = tryDecode(s.raw, len, s);
            if (fast != null) {
                return fast;
            }
            if (!imageIoCacheDisabled) {
                ImageIO.setUseCache(false);
                imageIoCacheDisabled = true;
            }
            return ImageIO.read(new ByteArrayInputStream(s.raw, 0, len));
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                }
            }
            Scratch s = SCRATCH.get();
            s.trimIfHuge();
        }
    }

    private static int readAll(InputStream in, Scratch s) throws IOException {
        byte[] buf = s.raw;
        int pos = 0;
        while (true) {
            if (pos >= buf.length) {
                buf = Arrays.copyOf(buf, buf.length << 1);
                s.raw = buf;
            }
            int n = in.read(buf, pos, buf.length - pos);
            if (n < 0) {
                break;
            }
            pos += n;
        }
        return pos;
    }

    private static BufferedImage tryDecode(byte[] data, int len, Scratch s) {
        if (len < 33 || readLongBE(data, 0) != PNG_SIG_HI) {
            return null;
        }
        int off = 8;
        int width = 0;
        int height = 0;
        int bitDepth = 0;
        int colorType = -1;
        boolean sawIhdr = false;
        boolean sawIend = false;

        int idatLen = 0;
        byte[] idatBuf = s.idat;
        int[] palette = null;
        boolean hasTrnsKey = false;
        int trnsGray = 0;
        int trnsR = 0;
        int trnsG = 0;
        int trnsB = 0;
        byte[] trnsBytes = null;

        while (off + 12 <= len) {
            int chunkLen = readIntBE(data, off);
            int chunkType = readIntBE(data, off + 4);
            int dataStart = off + 8;
            if (chunkLen < 0 || dataStart + chunkLen + 4 > len) {
                return null;
            }
            if (chunkType == CHUNK_IHDR) {
                if (sawIhdr || chunkLen != 13) {
                    return null;
                }
                width = readIntBE(data, dataStart);
                height = readIntBE(data, dataStart + 4);
                bitDepth = data[dataStart + 8] & 0xFF;
                colorType = data[dataStart + 9] & 0xFF;
                int compression = data[dataStart + 10] & 0xFF;
                int filter = data[dataStart + 11] & 0xFF;
                int interlace = data[dataStart + 12] & 0xFF;
                if (width <= 0 || height <= 0 || bitDepth != 8 || compression != 0 || filter != 0 || interlace != 0) {
                    return null;
                }
                // Java 8 ImageIO gamma-converts CS_GRAY (ct=0/4) to sRGB; fall back for exact parity.
                if (colorType != 2 && colorType != 3 && colorType != 6) {
                    return null;
                }
                if ((long) width * (long) height > (1L << 26)) {
                    return null;
                }
                sawIhdr = true;
            } else if (chunkType == CHUNK_PLTE) {
                if (!sawIhdr || chunkLen == 0 || chunkLen % 3 != 0 || chunkLen > 768) {
                    return null;
                }
                int count = chunkLen / 3;
                palette = new int[count];
                for (int i = 0; i < count; i++) {
                    int pr = data[dataStart + i * 3] & 0xFF;
                    int pg = data[dataStart + i * 3 + 1] & 0xFF;
                    int pb = data[dataStart + i * 3 + 2] & 0xFF;
                    palette[i] = 0xFF000000 | (pr << 16) | (pg << 8) | pb;
                }
            } else if (chunkType == CHUNK_GAMA || chunkType == CHUNK_ICCP) {
                return null;
            } else if (chunkType == CHUNK_TRNS) {
                if (!sawIhdr) {
                    return null;
                }
                if (colorType == 3) {
                    trnsBytes = Arrays.copyOfRange(data, dataStart, dataStart + chunkLen);
                } else {
                    // Java 8 ImageIO ignores tRNS on RGB (ct=2); fall back for exact parity.
                    return null;
                }
            } else if (chunkType == CHUNK_IDAT) {
                if (!sawIhdr) {
                    return null;
                }
                if (idatLen + chunkLen > idatBuf.length) {
                    int newSize = Math.max(idatBuf.length << 1, idatLen + chunkLen);
                    idatBuf = Arrays.copyOf(idatBuf, newSize);
                    s.idat = idatBuf;
                }
                System.arraycopy(data, dataStart, idatBuf, idatLen, chunkLen);
                idatLen += chunkLen;
            } else if (chunkType == CHUNK_IEND) {
                sawIend = true;
                break;
            }
            off = dataStart + chunkLen + 4;
        }

        if (!sawIhdr || !sawIend || idatLen == 0) {
            return null;
        }
        if (colorType == 3) {
            if (palette == null) {
                return null;
            }
            if (trnsBytes != null) {
                int n = Math.min(trnsBytes.length, palette.length);
                for (int i = 0; i < n; i++) {
                    palette[i] = ((trnsBytes[i] & 0xFF) << 24) | (palette[i] & 0x00FFFFFF);
                }
            }
        }

        int bpp;
        switch (colorType) {
            case 0:
            case 3:
                bpp = 1;
                break;
            case 4:
                bpp = 2;
                break;
            case 2:
                bpp = 3;
                break;
            case 6:
                bpp = 4;
                break;
            default:
                return null;
        }

        int rowBytes = width * bpp;
        int stride = rowBytes + 1;
        long totalRaw = (long) stride * (long) height;
        if (totalRaw > (1L << 27)) {
            return null;
        }
        int needed = (int) totalRaw;
        if (s.inflated.length < needed) {
            s.inflated = new byte[needed];
        }
        Inflater inf = s.inflater;
        inf.reset();
        inf.setInput(idatBuf, 0, idatLen);
        int produced = 0;
        try {
            while (produced < needed) {
                int n = inf.inflate(s.inflated, produced, needed - produced);
                if (n == 0) {
                    if (inf.finished() || inf.needsInput() || inf.needsDictionary()) {
                        break;
                    }
                }
                produced += n;
            }
        } catch (DataFormatException e) {
            return null;
        }
        if (produced < needed) {
            return null;
        }

        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        int[] pixels = ((DataBufferInt) img.getRaster().getDataBuffer()).getData();
        byte[] raw = s.inflated;
        if (s.prevRow.length < rowBytes) {
            s.prevRow = new byte[rowBytes];
        }
        byte[] prev = s.prevRow;
        Arrays.fill(prev, 0, rowBytes, (byte) 0);

        for (int y = 0; y < height; y++) {
            int rowBase = y * stride;
            int filter = raw[rowBase] & 0xFF;
            int curOff = rowBase + 1;
            if (!unfilterRow(raw, curOff, prev, rowBytes, bpp, filter)) {
                return null;
            }
            int dstOff = y * width;
            switch (colorType) {
                case 6: // RGBA
                    for (int x = 0, i = curOff; x < width; x++, i += 4) {
                        int r = raw[i] & 0xFF;
                        int g = raw[i + 1] & 0xFF;
                        int b = raw[i + 2] & 0xFF;
                        int a = raw[i + 3] & 0xFF;
                        pixels[dstOff + x] = (a << 24) | (r << 16) | (g << 8) | b;
                    }
                    break;
                case 2: // RGB
                    for (int x = 0, i = curOff; x < width; x++, i += 3) {
                        int r = raw[i] & 0xFF;
                        int g = raw[i + 1] & 0xFF;
                        int b = raw[i + 2] & 0xFF;
                        int a = (hasTrnsKey && r == trnsR && g == trnsG && b == trnsB) ? 0 : 0xFF000000;
                        pixels[dstOff + x] = a | (r << 16) | (g << 8) | b;
                    }
                    break;
                case 3: // Indexed
                    for (int x = 0, i = curOff; x < width; x++, i++) {
                        int idx = raw[i] & 0xFF;
                        if (idx >= palette.length) {
                            return null;
                        }
                        pixels[dstOff + x] = palette[idx];
                    }
                    break;
                case 4: // Gray + Alpha
                    for (int x = 0, i = curOff; x < width; x++, i += 2) {
                        int v = raw[i] & 0xFF;
                        int a = raw[i + 1] & 0xFF;
                        pixels[dstOff + x] = (a << 24) | (v << 16) | (v << 8) | v;
                    }
                    break;
                case 0: // Grayscale
                    for (int x = 0, i = curOff; x < width; x++, i++) {
                        int v = raw[i] & 0xFF;
                        int a = (hasTrnsKey && v == trnsGray) ? 0 : 0xFF000000;
                        pixels[dstOff + x] = a | (v << 16) | (v << 8) | v;
                    }
                    break;
                default:
                    return null;
            }
            System.arraycopy(raw, curOff, prev, 0, rowBytes);
        }
        return img;
    }

    private static boolean unfilterRow(byte[] raw, int curOff, byte[] prev, int rowBytes, int bpp, int filter) {
        switch (filter) {
            case 0: // None
                return true;
            case 1: // Sub
                for (int i = bpp; i < rowBytes; i++) {
                    raw[curOff + i] = (byte) (raw[curOff + i] + raw[curOff + i - bpp]);
                }
                return true;
            case 2: // Up
                for (int i = 0; i < rowBytes; i++) {
                    raw[curOff + i] = (byte) (raw[curOff + i] + prev[i]);
                }
                return true;
            case 3: // Average
                for (int i = 0; i < rowBytes; i++) {
                    int a = i >= bpp ? (raw[curOff + i - bpp] & 0xFF) : 0;
                    int b = prev[i] & 0xFF;
                    raw[curOff + i] = (byte) (raw[curOff + i] + ((a + b) >>> 1));
                }
                return true;
            case 4: // Paeth
                for (int i = 0; i < rowBytes; i++) {
                    int a = i >= bpp ? (raw[curOff + i - bpp] & 0xFF) : 0;
                    int b = prev[i] & 0xFF;
                    int c = i >= bpp ? (prev[i - bpp] & 0xFF) : 0;
                    raw[curOff + i] = (byte) (raw[curOff + i] + paeth(a, b, c));
                }
                return true;
            default:
                return false;
        }
    }

    private static int paeth(int a, int b, int c) {
        int p = a + b - c;
        int pa = p >= a ? p - a : a - p;
        int pb = p >= b ? p - b : b - p;
        int pc = p >= c ? p - c : c - p;
        if (pa <= pb && pa <= pc) {
            return a;
        }
        return pb <= pc ? b : c;
    }

    private static int readIntBE(byte[] b, int off) {
        return ((b[off] & 0xFF) << 24)
            | ((b[off + 1] & 0xFF) << 16)
            | ((b[off + 2] & 0xFF) << 8)
            | (b[off + 3] & 0xFF);
    }

    private static long readLongBE(byte[] b, int off) {
        return (((long) readIntBE(b, off)) << 32) | (readIntBE(b, off + 4) & 0xFFFFFFFFL);
    }

    private static final class Scratch {
        byte[] raw = new byte[16384];
        byte[] idat = new byte[16384];
        byte[] inflated = new byte[16384];
        byte[] prevRow = new byte[4096];
        final Inflater inflater = new Inflater();

        void trimIfHuge() {
            if (raw.length > MAX_RETAINED_BYTES) raw = new byte[16384];
            if (idat.length > MAX_RETAINED_BYTES) idat = new byte[16384];
            if (inflated.length > MAX_RETAINED_BYTES) inflated = new byte[16384];
            if (prevRow.length > MAX_RETAINED_BYTES) prevRow = new byte[4096];
        }
    }
}
