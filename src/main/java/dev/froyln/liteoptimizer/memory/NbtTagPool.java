package dev.froyln.liteoptimizer.memory;

import dev.froyln.liteoptimizer.mixin.memory.nbt_tag_pooling.NBTBaseInvoker;

import java.io.DataInput;
import java.io.IOException;
import java.util.Objects;

import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTSizeTracker;
import net.minecraft.nbt.NBTTagByte;
import net.minecraft.nbt.NBTTagDouble;
import net.minecraft.nbt.NBTTagFloat;
import net.minecraft.nbt.NBTTagInt;
import net.minecraft.nbt.NBTTagLong;
import net.minecraft.nbt.NBTTagShort;
import net.minecraft.nbt.NBTTagString;

/**
 * Canonical immutable caches for common primitive and empty-string NBT tags.
 *
 * <p>Callers must only use these instances at value-known sites ({@code set*}, {@code readNBT},
 * {@code NBTTagList.read}, and {@code copy()}) — never from {@code NBTBase.create(byte)}, because
 * vanilla immediately mutates freshly created tags inside package-private {@code read(...)}.
 */
public final class NbtTagPool {
    private static final int MIN_CACHE = -128;
    private static final int MAX_CACHE = 1024;
    private static final int CACHE_SIZE = MAX_CACHE - MIN_CACHE + 1;

    private static final NBTTagByte[] BYTE_CACHE = new NBTTagByte[256];
    private static final NBTTagShort[] SHORT_CACHE = new NBTTagShort[CACHE_SIZE];
    private static final NBTTagInt[] INT_CACHE = new NBTTagInt[CACHE_SIZE];
    private static final NBTTagLong[] LONG_CACHE = new NBTTagLong[CACHE_SIZE];

    private static final int FLOAT_ZERO_BITS = Float.floatToRawIntBits(0.0F);
    private static final int FLOAT_ONE_BITS = Float.floatToRawIntBits(1.0F);
    private static final NBTTagFloat FLOAT_ZERO = new NBTTagFloat(0.0F);
    private static final NBTTagFloat FLOAT_ONE = new NBTTagFloat(1.0F);

    private static final long DOUBLE_ZERO_BITS = Double.doubleToRawLongBits(0.0D);
    private static final long DOUBLE_ONE_BITS = Double.doubleToRawLongBits(1.0D);
    private static final NBTTagDouble DOUBLE_ZERO = new NBTTagDouble(0.0D);
    private static final NBTTagDouble DOUBLE_ONE = new NBTTagDouble(1.0D);

    private static final NBTTagString EMPTY_STRING = new NBTTagString("");

    static {
        for (int i = 0; i < 256; i++) {
            BYTE_CACHE[i] = new NBTTagByte((byte) (i - 128));
        }
        for (int i = 0; i < CACHE_SIZE; i++) {
            int val = i + MIN_CACHE;
            SHORT_CACHE[i] = new NBTTagShort((short) val);
            INT_CACHE[i] = new NBTTagInt(val);
            LONG_CACHE[i] = new NBTTagLong(val);
        }
    }

    private NbtTagPool() {
    }

    public static NBTTagByte ofByte(byte value) {
        return BYTE_CACHE[value + 128];
    }

    public static NBTTagShort ofShort(short value) {
        if (value >= MIN_CACHE && value <= MAX_CACHE) {
            return SHORT_CACHE[value - MIN_CACHE];
        }
        return new NBTTagShort(value);
    }

    public static NBTTagInt ofInt(int value) {
        if (value >= MIN_CACHE && value <= MAX_CACHE) {
            return INT_CACHE[value - MIN_CACHE];
        }
        return new NBTTagInt(value);
    }

    public static NBTTagLong ofLong(long value) {
        if (value >= MIN_CACHE && value <= MAX_CACHE) {
            return LONG_CACHE[(int) value - MIN_CACHE];
        }
        return new NBTTagLong(value);
    }

    public static NBTTagFloat ofFloat(float value) {
        int bits = Float.floatToRawIntBits(value);
        if (bits == FLOAT_ZERO_BITS) {
            return FLOAT_ZERO;
        }
        if (bits == FLOAT_ONE_BITS) {
            return FLOAT_ONE;
        }
        return new NBTTagFloat(value);
    }

    public static NBTTagDouble ofDouble(double value) {
        long bits = Double.doubleToRawLongBits(value);
        if (bits == DOUBLE_ZERO_BITS) {
            return DOUBLE_ZERO;
        }
        if (bits == DOUBLE_ONE_BITS) {
            return DOUBLE_ONE;
        }
        return new NBTTagDouble(value);
    }

    public static NBTTagString ofString(String value) {
        Objects.requireNonNull(value, "Null string not allowed");
        if (value.isEmpty()) {
            return EMPTY_STRING;
        }
        return new NBTTagString(value);
    }

    /** Charge the full list cost, but grow large lists only as their elements are decoded. */
    public static int initialListCapacity(byte type, int count, NBTSizeTracker tracker) throws IOException {
        if (count < 0) {
            throw new IOException("Negative NBT list length: " + count);
        }
        // Match vanilla NBTTagList.read: only tagType == 0 with non-empty count is rejected here;
        // unknown non-zero IDs delegate to NBTBase.create(type) so modded tag types keep working.
        if (type == 0 && count > 0) {
            throw new RuntimeException("Missing type on ListTag");
        }
        tracker.read(32L * count);
        return Math.min(count, 1024);
    }

    public static boolean isPoolableId(byte id) {
        return (id >= 1 && id <= 6) || id == 8;
    }

    /**
     * Reads a poolable primitive or string tag with exact vanilla 1.12.2 {@link NBTSizeTracker}
     * bit accounting, returning {@code null} for non-poolable tag IDs.
     */
    public static NBTBase readPooledTag(byte id, DataInput input, NBTSizeTracker sizeTracker) throws IOException {
        switch (id) {
            case 1:
                sizeTracker.read(72L);
                return ofByte(input.readByte());
            case 2:
                sizeTracker.read(80L);
                return ofShort(input.readShort());
            case 3:
                sizeTracker.read(96L);
                return ofInt(input.readInt());
            case 4:
                sizeTracker.read(128L);
                return ofLong(input.readLong());
            case 5:
                sizeTracker.read(96L);
                return ofFloat(input.readFloat());
            case 6:
                sizeTracker.read(128L);
                return ofDouble(input.readDouble());
            case 8:
                sizeTracker.read(288L);
                String s = input.readUTF();
                sizeTracker.read(16L * s.length());
                return ofString(s);
            default:
                return null;
        }
    }

    /** Decodes a non-poolable tag element via the {@link NBTBaseInvoker} bridge outside mixin bytecode. */
    public static void readNonPooledTag(NBTBase tag, DataInput input, int depth, NBTSizeTracker sizeTracker) throws IOException {
        ((NBTBaseInvoker) tag).liteoptimizer$read(input, depth, sizeTracker);
    }
}
