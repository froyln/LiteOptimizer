package dev.froyln.liteoptimizer.memory;

import java.util.List;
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

    /** Transfer ownership to the decoder output only after it accepts the buffer. */
    public static void emit(List<Object> out, ByteBuf buffer) {
        boolean accepted = false;
        try {
            accepted = out.add(buffer);
            if (!accepted) throw new IllegalStateException("Decoder output rejected buffer");
        } finally {
            if (!accepted) buffer.release();
        }
    }

    public static int readVarInt(ByteBuf buf) {
        int result = 0;
        for (int shift = 0; shift <= 28; shift += 7) {
            if (!buf.isReadable()) {
                throw new CorruptedFrameException("Incomplete VarInt");
            }
            int next = buf.readUnsignedByte();
            if (shift == 28 && (next & 0xf0) != 0) {
                throw new CorruptedFrameException("VarInt too big");
            }
            result |= (next & 127) << shift;
            if (next < 128) return result;
        }
        throw new CorruptedFrameException("VarInt too big");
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
            boolean arrayBacked = out.hasArray();
            byte[] dest = arrayBacked ? out.array() : new byte[uncompressedSize];
            int offset = arrayBacked ? out.arrayOffset() : 0;
            int total = 0;
            while (total < uncompressedSize) {
                int n = inflater.inflate(dest, offset + total, uncompressedSize - total);
                if (n == 0) {
                    throw new DataFormatException("Compressed packet ended before its declared length");
                }
                total += n;
            }
            // Allow zlib to consume the trailer when the last output byte filled the buffer.
            if (!inflater.finished() && (inflater.inflate(new byte[1]) != 0 || !inflater.finished())) {
                throw new DataFormatException("Compressed packet exceeds its declared length or lacks a trailer");
            }
            if (inflater.getRemaining() != 0) {
                throw new DataFormatException("Trailing bytes after compressed packet");
            }
            if (arrayBacked) {
                out.writerIndex(total);
            } else {
                out.writeBytes(dest);
            }
            return out;
        } catch (Throwable t) {
            out.release();
            throw t;
        }
    }
}
