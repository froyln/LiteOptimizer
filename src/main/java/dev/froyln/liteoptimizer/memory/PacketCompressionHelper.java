package dev.froyln.liteoptimizer.memory;

import java.util.Arrays;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.CorruptedFrameException;

/**
 * Allocation-light helpers for Netty VarInt framing and packet zlib compression/decompression.
 */
public final class PacketCompressionHelper {
    public static final int MAX_REUSABLE_BUFFER = 256 * 1024;
    public static final int MAX_UNCOMPRESSED_SIZE = 2097152;

    private PacketCompressionHelper() {
    }

    public static int readVarInt(ByteBuf buf) {
        int result = 0;
        int bytesRead = 0;
        byte b;
        do {
            b = buf.readByte();
            result |= (b & 127) << (bytesRead++ * 7);
            if (bytesRead > 5) {
                throw new RuntimeException("VarInt too big");
            }
        } while ((b & 128) == 128);
        return result;
    }

    public static void writeVarInt(ByteBuf buf, int value) {
        while ((value & -128) != 0) {
            buf.writeByte((value & 127) | 128);
            value >>>= 7;
        }
        buf.writeByte(value);
    }

    /**
     * Reads a 1-3 byte VarInt frame length directly from {@code in} without temporary arrays or
     * wrapper buffers. Returns {@code -1} if {@code in} runs out of readable bytes.
     */
    public static int readVarInt21(ByteBuf in) {
        int result = 0;
        for (int i = 0; i < 3; i++) {
            if (!in.isReadable()) {
                return -1;
            }
            byte b = in.readByte();
            result |= (b & 127) << (i * 7);
            if (b >= 0) {
                return result;
            }
        }
        throw new CorruptedFrameException("length wider than 21-bit");
    }

    /**
     * Returns a scratch byte array of at least {@code needed} bytes. Callers should only store the
     * returned array back onto their handler field when {@code needed <= MAX_REUSABLE_BUFFER}.
     */
    public static byte[] acquireScratch(byte[] current, int needed) {
        if (needed > MAX_REUSABLE_BUFFER) {
            return new byte[needed];
        }
        if (current == null || current.length < needed) {
            return new byte[needed];
        }
        return current;
    }

    /**
     * Inflates {@code uncompressedSize} bytes directly into a Netty heap {@link ByteBuf} when
     * backed by an array, releasing the buffer if inflation throws.
     */
    public static ByteBuf inflateToBuffer(ChannelHandlerContext ctx, Inflater inflater, int uncompressedSize) throws DataFormatException {
        ByteBuf out = ctx != null ? ctx.alloc().heapBuffer(uncompressedSize) : Unpooled.buffer(uncompressedSize);
        try {
            if (out.hasArray()) {
                byte[] dest = out.array();
                int destOffset = out.arrayOffset();
                int total = 0;
                while (total < uncompressedSize) {
                    int n = inflater.inflate(dest, destOffset + total, uncompressedSize - total);
                    if (n == 0) {
                        if (inflater.finished() || inflater.needsDictionary() || inflater.needsInput()) {
                            break;
                        }
                    }
                    total += n;
                }
                if (total < uncompressedSize) {
                    Arrays.fill(dest, destOffset + total, destOffset + uncompressedSize, (byte) 0);
                }
                out.writerIndex(uncompressedSize);
            } else {
                byte[] tmp = new byte[uncompressedSize];
                int total = 0;
                while (total < uncompressedSize) {
                    int n = inflater.inflate(tmp, total, uncompressedSize - total);
                    if (n == 0) {
                        if (inflater.finished() || inflater.needsDictionary() || inflater.needsInput()) {
                            break;
                        }
                    }
                    total += n;
                }
                out.writeBytes(tmp);
            }
            return out;
        } catch (Throwable t) {
            out.release();
            throw t;
        }
    }
}
