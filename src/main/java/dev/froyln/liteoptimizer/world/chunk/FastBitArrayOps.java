package dev.froyln.liteoptimizer.world.chunk;

/**
 * Specialized 4/8/16-bit and unsigned-shift general fast paths for {@code net.minecraft.util.BitArray}
 * without Apache Commons {@code Validate.inclusiveBetween} boxing overhead.
 */
public final class FastBitArrayOps {
    private FastBitArrayOps() {
    }

    public static int getAt(long[] longArray, int bitsPerEntry, long maxEntryValue, int arraySize, int index) {
        if (index < 0 || index >= arraySize) {
            throw new IllegalArgumentException("Index out of bounds: " + index + " (size " + arraySize + ")");
        }
        if (bitsPerEntry == 4) {
            return (int) ((longArray[index >>> 4] >>> ((index & 15) << 2)) & 15L);
        }
        if (bitsPerEntry == 8) {
            return (int) ((longArray[index >>> 3] >>> ((index & 7) << 3)) & 255L);
        }
        if (bitsPerEntry == 16) {
            return (int) ((longArray[index >>> 2] >>> ((index & 3) << 4)) & 65535L);
        }
        int bitIdx = index * bitsPerEntry;
        int startWord = bitIdx >>> 6;
        int endWord = (bitIdx + bitsPerEntry - 1) >>> 6;
        int bitOff = bitIdx & 63;
        if (startWord == endWord) {
            return (int) ((longArray[startWord] >>> bitOff) & maxEntryValue);
        }
        int shift = 64 - bitOff;
        return (int) (((longArray[startWord] >>> bitOff) | (longArray[endWord] << shift)) & maxEntryValue);
    }

    public static void setAt(long[] longArray, int bitsPerEntry, long maxEntryValue, int arraySize, int index, int value) {
        if (index < 0 || index >= arraySize) {
            throw new IllegalArgumentException("Index out of bounds: " + index + " (size " + arraySize + ")");
        }
        long lv = (long) value;
        if (lv < 0L || lv > maxEntryValue) {
            throw new IllegalArgumentException("Value out of bounds: " + value + " (max " + maxEntryValue + ")");
        }
        if (bitsPerEntry == 4) {
            int word = index >>> 4;
            int shift = (index & 15) << 2;
            longArray[word] = (longArray[word] & ~(15L << shift)) | ((lv & 15L) << shift);
            return;
        }
        if (bitsPerEntry == 8) {
            int word = index >>> 3;
            int shift = (index & 7) << 3;
            longArray[word] = (longArray[word] & ~(255L << shift)) | ((lv & 255L) << shift);
            return;
        }
        if (bitsPerEntry == 16) {
            int word = index >>> 2;
            int shift = (index & 3) << 4;
            longArray[word] = (longArray[word] & ~(65535L << shift)) | ((lv & 65535L) << shift);
            return;
        }
        int bitIdx = index * bitsPerEntry;
        int startWord = bitIdx >>> 6;
        int endWord = (bitIdx + bitsPerEntry - 1) >>> 6;
        int bitOff = bitIdx & 63;
        longArray[startWord] = (longArray[startWord] & ~(maxEntryValue << bitOff)) | ((lv & maxEntryValue) << bitOff);
        if (startWord != endWord) {
            int lowBits = 64 - bitOff;
            int highBits = bitsPerEntry - lowBits;
            longArray[endWord] = ((longArray[endWord] >>> highBits) << highBits) | ((lv & maxEntryValue) >>> lowBits);
        }
    }
}
