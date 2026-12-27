package me.jellysquid.mods.sodium.client.render.chunk.compile;

import me.jellysquid.mods.sodium.client.model.vertex.type.ChunkVertexType;
import me.jellysquid.mods.sodium.client.render.chunk.format.hfp.HFPModelVertexType;
import me.jellysquid.mods.sodium.client.render.chunk.format.sfp.SFPModelVertexType;

import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.util.Arrays;

public class ChunkBufferSorter {
    private static final int INSERTION_SORT_THRESHOLD = 16;
    private static final int MAX_RETAINED_QUADS = 16384;

    private static final ThreadLocal<SortScratch> SCRATCH = ThreadLocal.withInitial(SortScratch::new);

    public static boolean sortStandardFormat(ChunkVertexType vertexType, ByteBuffer buffer, int bufferLen, float x, float y, float z) {
        boolean isCompact;

        if (vertexType.getClass() == HFPModelVertexType.class) {
            isCompact = true;
        } else if (vertexType.getClass() == SFPModelVertexType.class) {
            isCompact = false;
        } else {
            return false; // ignore unsupported vertex types to avoid corruption
        }

        int vertexStride = vertexType.getBufferVertexFormat().getStride();
        int quadBytes = vertexStride * 4;
        int quadCount = bufferLen / quadBytes;
        if (quadCount <= 1) {
            return false;
        }

        int basePos = ((Buffer) buffer).position();

        SortScratch scratch = SCRATCH.get();
        scratch.ensureQuadBuffers(quadBytes);

        float[] distanceArray;
        int[] indicesArray;
        int[] workArray;
        long[] visitedBits;
        if (quadCount <= MAX_RETAINED_QUADS) {
            scratch.ensureCapacity(quadCount);
            distanceArray = scratch.distances;
            indicesArray = scratch.indices;
            workArray = scratch.work;
            visitedBits = scratch.visited;
        } else {
            distanceArray = new float[quadCount];
            indicesArray = new int[quadCount];
            workArray = new int[quadCount];
            visitedBits = new long[(quadCount + 63) >>> 6];
        }

        if (isCompact) {
            for (int quadIdx = 0; quadIdx < quadCount; ++quadIdx) {
                distanceArray[quadIdx] = getDistanceSqHFP(buffer, x, y, z, vertexStride, basePos + (quadIdx * quadBytes));
                indicesArray[quadIdx] = quadIdx;
                workArray[quadIdx] = quadIdx;
            }
        } else {
            for (int quadIdx = 0; quadIdx < quadCount; ++quadIdx) {
                distanceArray[quadIdx] = getDistanceSqSFP(buffer, x, y, z, vertexStride, basePos + (quadIdx * quadBytes));
                indicesArray[quadIdx] = quadIdx;
                workArray[quadIdx] = quadIdx;
            }
        }

        mergeSort(workArray, indicesArray, distanceArray, 0, quadCount);

        boolean sorted = true;
        for (int i = 0; i < quadCount; i++) {
            if (indicesArray[i] != i) {
                sorted = false;
                break;
            }
        }
        if (sorted) {
            return false;
        }

        rearrangeQuads(buffer, indicesArray, visitedBits, quadCount, quadBytes, basePos, scratch.tmpQuad, scratch.moveQuad);
        return true;
    }

    /**
     * Analyzes translucent quad centroids to detect single-plane sections (flat water/ice/glass walls)
     * so plane-aware sorting skips re-sorts until the camera actually crosses that plane.
     */
    public static TranslucentPlaneInfo analyzeTranslucentQuads(
            ChunkVertexType vertexType, ByteBuffer buffer, int bufferLen, float offsetX, float offsetY, float offsetZ) {
        boolean isCompact;
        if (vertexType.getClass() == HFPModelVertexType.class) {
            isCompact = true;
        } else if (vertexType.getClass() == SFPModelVertexType.class) {
            isCompact = false;
        } else {
            return new TranslucentPlaneInfo(0, -1, 0.0F);
        }
        int vertexStride = vertexType.getBufferVertexFormat().getStride();
        int quadBytes = vertexStride * 4;
        int quadCount = bufferLen / quadBytes;
        if (quadCount <= 1) {
            return new TranslucentPlaneInfo(quadCount, -1, 0.0F);
        }
        int basePos = ((Buffer) buffer).position();
        boolean sameX = true;
        boolean sameY = true;
        boolean sameZ = true;
        float refX = 0.0F;
        float refY = 0.0F;
        float refZ = 0.0F;
        for (int q = 0; q < quadCount; q++) {
            int start = basePos + q * quadBytes;
            float cx;
            float cy;
            float cz;
            if (isCompact) {
                cx = (normalizeShort(buffer.getShort(start))
                    + normalizeShort(buffer.getShort(start + vertexStride))
                    + normalizeShort(buffer.getShort(start + vertexStride * 2))
                    + normalizeShort(buffer.getShort(start + vertexStride * 3))) * 0.25F;
                cy = (normalizeShort(buffer.getShort(start + 2))
                    + normalizeShort(buffer.getShort(start + vertexStride + 2))
                    + normalizeShort(buffer.getShort(start + vertexStride * 2 + 2))
                    + normalizeShort(buffer.getShort(start + vertexStride * 3 + 2))) * 0.25F;
                cz = (normalizeShort(buffer.getShort(start + 4))
                    + normalizeShort(buffer.getShort(start + vertexStride + 4))
                    + normalizeShort(buffer.getShort(start + vertexStride * 2 + 4))
                    + normalizeShort(buffer.getShort(start + vertexStride * 3 + 4))) * 0.25F;
            } else {
                cx = (buffer.getFloat(start)
                    + buffer.getFloat(start + vertexStride)
                    + buffer.getFloat(start + vertexStride * 2)
                    + buffer.getFloat(start + vertexStride * 3)) * 0.25F;
                cy = (buffer.getFloat(start + 4)
                    + buffer.getFloat(start + vertexStride + 4)
                    + buffer.getFloat(start + vertexStride * 2 + 4)
                    + buffer.getFloat(start + vertexStride * 3 + 4)) * 0.25F;
                cz = (buffer.getFloat(start + 8)
                    + buffer.getFloat(start + vertexStride + 8)
                    + buffer.getFloat(start + vertexStride * 2 + 8)
                    + buffer.getFloat(start + vertexStride * 3 + 8)) * 0.25F;
            }
            if (q == 0) {
                refX = cx;
                refY = cy;
                refZ = cz;
            } else {
                if (sameX && Math.abs(cx - refX) > 1.0E-3F) sameX = false;
                if (sameY && Math.abs(cy - refY) > 1.0E-3F) sameY = false;
                if (sameZ && Math.abs(cz - refZ) > 1.0E-3F) sameZ = false;
                if (!sameX && !sameY && !sameZ) {
                    return new TranslucentPlaneInfo(quadCount, -1, 0.0F);
                }
            }
        }
        if (sameY) {
            return new TranslucentPlaneInfo(quadCount, 1, refY + offsetY);
        }
        if (sameX) {
            return new TranslucentPlaneInfo(quadCount, 0, refX + offsetX);
        }
        if (sameZ) {
            return new TranslucentPlaneInfo(quadCount, 2, refZ + offsetZ);
        }
        return new TranslucentPlaneInfo(quadCount, -1, 0.0F);
    }

    public static final class TranslucentPlaneInfo {
        public final int quadCount;
        public final int planeAxis; // -1 multi-plane, 0=X, 1=Y, 2=Z
        public final float planeCoord;

        public TranslucentPlaneInfo(int quadCount, int planeAxis, float planeCoord) {
            this.quadCount = quadCount;
            this.planeAxis = planeAxis;
            this.planeCoord = planeCoord;
        }
    }

    private static void mergeSort(int[] src, int[] dst, float[] distances, int from, int to) {
        int len = to - from;
        if (len <= INSERTION_SORT_THRESHOLD) {
            for (int i = from + 1; i < to; i++) {
                int key = dst[i];
                float keyDist = distances[key];
                int j = i - 1;
                while (j >= from && Float.compare(keyDist, distances[dst[j]]) > 0) {
                    dst[j + 1] = dst[j];
                    j--;
                }
                dst[j + 1] = key;
            }
            return;
        }

        int mid = (from + to) >>> 1;
        mergeSort(dst, src, distances, from, mid);
        mergeSort(dst, src, distances, mid, to);

        if (Float.compare(distances[src[mid]], distances[src[mid - 1]]) <= 0) {
            System.arraycopy(src, from, dst, from, len);
            return;
        }

        int i = from;
        int j = mid;
        for (int k = from; k < to; k++) {
            if (j >= to || (i < mid && Float.compare(distances[src[j]], distances[src[i]]) <= 0)) {
                dst[k] = src[i++];
            } else {
                dst[k] = src[j++];
            }
        }
    }

    private static void rearrangeQuads(ByteBuffer quadBuffer, int[] indicesArray, long[] visited,
                                       int quadCount, int quadBytes, int origPos, byte[] tmpQuad, byte[] moveQuad) {
        int origLimit = ((Buffer) quadBuffer).limit();
        Arrays.fill(visited, 0, (quadCount + 63) >>> 6, 0L);

        ((Buffer) quadBuffer).limit(Math.max(origLimit, origPos + quadCount * quadBytes));
        try {
            for (int l = 0; l < quadCount; l++) {
                if ((visited[l >>> 6] & (1L << l)) != 0L) {
                    continue;
                }

                int m = indicesArray[l];
                if (m != l) {
                    readQuad(quadBuffer, origPos + m * quadBytes, tmpQuad, quadBytes);

                    int n = m;
                    for (int o = indicesArray[m]; n != l; o = indicesArray[o]) {
                        readQuad(quadBuffer, origPos + o * quadBytes, moveQuad, quadBytes);
                        writeQuad(quadBuffer, origPos + n * quadBytes, moveQuad, quadBytes);

                        visited[n >>> 6] |= (1L << n);
                        n = o;
                    }

                    writeQuad(quadBuffer, origPos + l * quadBytes, tmpQuad, quadBytes);
                }

                visited[l >>> 6] |= (1L << l);
            }
        } finally {
            ((Buffer) quadBuffer).limit(origLimit);
            ((Buffer) quadBuffer).position(origPos);
        }
    }

    private static void readQuad(ByteBuffer buffer, int offset, byte[] dst, int len) {
        ((Buffer) buffer).position(offset);
        buffer.get(dst, 0, len);
    }

    private static void writeQuad(ByteBuffer buffer, int offset, byte[] src, int len) {
        ((Buffer) buffer).position(offset);
        buffer.put(src, 0, len);
    }

    private static float getDistanceSqSFP(ByteBuffer buffer, float xCenter, float yCenter, float zCenter, int vertexStride, int start) {
        int vertexBase = start;
        float x1 = buffer.getFloat(vertexBase);
        float y1 = buffer.getFloat(vertexBase + 4);
        float z1 = buffer.getFloat(vertexBase + 8);

        vertexBase += vertexStride;
        float x2 = buffer.getFloat(vertexBase);
        float y2 = buffer.getFloat(vertexBase + 4);
        float z2 = buffer.getFloat(vertexBase + 8);

        vertexBase += vertexStride;
        float x3 = buffer.getFloat(vertexBase);
        float y3 = buffer.getFloat(vertexBase + 4);
        float z3 = buffer.getFloat(vertexBase + 8);

        vertexBase += vertexStride;
        float x4 = buffer.getFloat(vertexBase);
        float y4 = buffer.getFloat(vertexBase + 4);
        float z4 = buffer.getFloat(vertexBase + 8);

        float xDist = ((x1 + x2 + x3 + x4) * 0.25F) - xCenter;
        float yDist = ((y1 + y2 + y3 + y4) * 0.25F) - yCenter;
        float zDist = ((z1 + z2 + z3 + z4) * 0.25F) - zCenter;

        return (xDist * xDist) + (yDist * yDist) + (zDist * zDist);
    }

    private static float normalizeShort(short s) {
        return (float) s / 1024.0f;
    }

    private static float getDistanceSqHFP(ByteBuffer buffer, float xCenter, float yCenter, float zCenter, int vertexStride, int start) {
        int vertexBase = start;
        float x1 = normalizeShort(buffer.getShort(vertexBase));
        float y1 = normalizeShort(buffer.getShort(vertexBase + 2));
        float z1 = normalizeShort(buffer.getShort(vertexBase + 4));

        vertexBase += vertexStride;
        float x2 = normalizeShort(buffer.getShort(vertexBase));
        float y2 = normalizeShort(buffer.getShort(vertexBase + 2));
        float z2 = normalizeShort(buffer.getShort(vertexBase + 4));

        vertexBase += vertexStride;
        float x3 = normalizeShort(buffer.getShort(vertexBase));
        float y3 = normalizeShort(buffer.getShort(vertexBase + 2));
        float z3 = normalizeShort(buffer.getShort(vertexBase + 4));

        vertexBase += vertexStride;
        float x4 = normalizeShort(buffer.getShort(vertexBase));
        float y4 = normalizeShort(buffer.getShort(vertexBase + 2));
        float z4 = normalizeShort(buffer.getShort(vertexBase + 4));

        float xDist = ((x1 + x2 + x3 + x4) * 0.25F) - xCenter;
        float yDist = ((y1 + y2 + y3 + y4) * 0.25F) - yCenter;
        float zDist = ((z1 + z2 + z3 + z4) * 0.25F) - zCenter;

        return (xDist * xDist) + (yDist * yDist) + (zDist * zDist);
    }

    private static final class SortScratch {
        float[] distances = new float[0];
        int[] indices = new int[0];
        int[] work = new int[0];
        long[] visited = new long[0];
        byte[] tmpQuad = new byte[0];
        byte[] moveQuad = new byte[0];

        void ensureQuadBuffers(int quadBytes) {
            if (this.tmpQuad.length < quadBytes) {
                this.tmpQuad = new byte[quadBytes];
                this.moveQuad = new byte[quadBytes];
            }
        }

        void ensureCapacity(int quadCount) {
            if (this.distances.length < quadCount) {
                int newCap = Math.max(64, Integer.highestOneBit(quadCount - 1) << 1);
                if (newCap > MAX_RETAINED_QUADS) {
                    newCap = MAX_RETAINED_QUADS;
                }
                this.distances = new float[newCap];
                this.indices = new int[newCap];
                this.work = new int[newCap];
            }
            int words = (quadCount + 63) >>> 6;
            if (this.visited.length < words) {
                this.visited = new long[words];
            }
        }
    }
}
