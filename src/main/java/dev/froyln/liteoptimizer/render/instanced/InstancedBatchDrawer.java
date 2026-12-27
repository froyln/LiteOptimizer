package dev.froyln.liteoptimizer.render.instanced;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;

import dev.froyln.liteoptimizer.config.Config;
import dev.froyln.liteoptimizer.config.Option;
import net.minecraft.client.renderer.GlStateManager;
import repack.joml.Matrix4f;

/**
 * Groups instanced entity or item draws by {@code (textureId, cull, alphaTest, alphaRef)} and
 * {@code meshId}, packs instance matrices/colors/lightmaps contiguously into a streaming VBO, and
 * flushes each state bucket in one {@code GL43.glMultiDrawArraysIndirect} (or GL31 fallback) call.
 */
public final class InstancedBatchDrawer {
    public static final int INSTANCE_STRIDE = 80; // mat4 (64B) + rgba (4B) + pad (4B) + lightUV (8B)
    private static final int FLOATS_PER_INSTANCE = 20;
    private static final int CMD_STRIDE = 16; // count, primCount, first, baseInstance

    private final Map<BucketKey, Bucket> buckets = new HashMap<BucketKey, Bucket>();
    private Bucket lastBucket;
    private final BucketKey lookupKey = new BucketKey();
    private final List<Bucket> activeBuckets = new ArrayList<Bucket>();

    private int totalInstances;
    private int vaoId;
    private int instanceVboId;
    private int indirectVboId;
    private int boundMegaVersion = -1;
    private int boundMegaVboId;
    private int boundInstanceBufferId;
    private int boundInstanceRingVersion = -1;
    private PersistentRingBuffer instanceRing;
    private PersistentRingBuffer indirectRing;
    private ByteBuffer instanceBuf;
    private ByteBuffer indirectBuf;

    public int getTotalInstances() {
        return totalInstances;
    }

    /** Pure-Java helper returning packed overlay bits at byte offset 68 (for tests). */
    public int getLastOverlayBitsForTest(int meshId, int textureId, boolean cull, boolean alphaTest, float alphaRef) {
        int alphaBits = alphaTest ? Float.floatToRawIntBits(alphaRef) : 0;
        this.lookupKey.set(textureId, cull, alphaTest, alphaBits);
        Bucket bucket = this.buckets.get(this.lookupKey);
        return bucket == null ? 0 : bucket.getLastOverlayBits(meshId);
    }

    public int getBucketCount() {
        return activeBuckets.size();
    }

    public void enqueue(
        int meshId,
        int textureId,
        boolean cull,
        boolean alphaTest,
        float alphaRef,
        Matrix4f modelView,
        int abgrColor,
        float blockLight,
        float skyLight
    ) {
        enqueue(meshId, textureId, cull, alphaTest, alphaRef, modelView, abgrColor, 0, blockLight, skyLight);
    }

    public void enqueue(
        int meshId,
        int textureId,
        boolean cull,
        boolean alphaTest,
        float alphaRef,
        Matrix4f modelView,
        int abgrColor,
        int abgrOverlay,
        float blockLight,
        float skyLight
    ) {
        int alphaBits = alphaTest ? Float.floatToRawIntBits(alphaRef) : 0;
        Bucket bucket = getOrCreateBucket(textureId, cull, alphaTest, alphaBits, alphaRef);
        bucket.append(meshId, modelView, abgrColor, abgrOverlay, blockLight, skyLight);
        this.totalInstances++;
    }

    public void enqueueForTest(int meshId, int textureId, boolean cull, boolean alphaTest, float alphaRef) {
        int alphaBits = alphaTest ? Float.floatToRawIntBits(alphaRef) : 0;
        Bucket bucket = getOrCreateBucket(textureId, cull, alphaTest, alphaBits, alphaRef);
        bucket.appendRaw(meshId);
        this.totalInstances++;
    }

    private Bucket getOrCreateBucket(int textureId, boolean cull, boolean alphaTest, int alphaBits, float alphaRef) {
        // Consecutive parts of a model normally share all four draw-state fields.
        Bucket last = this.lastBucket;
        if (last != null && last.textureId == textureId && last.cull == cull && last.alphaTest == alphaTest
                && (!alphaTest || Float.floatToRawIntBits(last.alphaRef) == alphaBits)) return last;
        this.lookupKey.set(textureId, cull, alphaTest, alphaBits);
        Bucket bucket = this.buckets.get(this.lookupKey);
        if (bucket == null) {
            BucketKey key = new BucketKey();
            key.set(textureId, cull, alphaTest, alphaBits);
            bucket = new Bucket(textureId, cull, alphaTest, alphaRef);
            this.buckets.put(key, bucket);
        }
        if (!bucket.activeThisFrame) {
            bucket.activeThisFrame = true;
            this.activeBuckets.add(bucket);
        }
        this.lastBucket = bucket;
        return bucket;
    }

    /** Builds indirect command metadata without requiring an OpenGL context (for unit tests). */
    public int[] buildCommandStatsForTest() {
        int bucketCount = this.activeBuckets.size();
        int cmdCount = 0;
        int instCount = 0;
        for (int b = 0; b < bucketCount; b++) {
            Bucket bucket = this.activeBuckets.get(b);
            cmdCount += bucket.activeMeshes.size();
            instCount += bucket.totalInstances;
        }
        return new int[] { bucketCount, cmdCount, instCount };
    }

    public void clearFrame() {
        for (int b = 0, n = this.activeBuckets.size(); b < n; b++) {
            this.activeBuckets.get(b).resetFrame();
        }
        this.lastBucket = null;
        this.activeBuckets.clear();
        this.totalInstances = 0;
    }

    private boolean gui;

    void flushGui(GeometryMegaVbo megaVbo) {
        gui = true;
        try {
            flush(megaVbo, true);
        } finally {
            gui = false;
        }
    }

    public void flush(GeometryMegaVbo megaVbo, boolean enableBlend) {
        flush(megaVbo, enableBlend, false, false);
    }

    public void flush(GeometryMegaVbo megaVbo, boolean enableBlend, boolean glint, boolean blendedTile) {
        if (this.totalInstances == 0) {
            return;
        }
        if (!InstancedEntityShader.isAvailable() || !megaVbo.ensureUploaded()) {
            clearFrame();
            return;
        }

        int totalInst = this.totalInstances;
        int totalCmds = 0;
        for (int b = 0, bn = this.activeBuckets.size(); b < bn; b++) {
            totalCmds += this.activeBuckets.get(b).activeMeshes.size();
        }
        int instBytes = totalInst * INSTANCE_STRIDE;
        boolean useIndirect = InstancedEntityShader.isIndirectSupported();
        int cmdBytes = totalCmds * CMD_STRIDE;

        boolean useRings = Config.isActive(Option.PERSISTENT_RING_BUFFERS) && PersistentRingBuffer.isSupported();
        ByteBuffer instTarget = null;
        ByteBuffer cmdTarget = null;
        int sliceBaseInstance = 0;
        long indirectBaseOffset = 0L;
        boolean usingInstRing = false;
        boolean usingCmdRing = false;

        if (useRings) {
            if (this.instanceRing == null) {
                this.instanceRing = new PersistentRingBuffer(GL15.GL_ARRAY_BUFFER, INSTANCE_STRIDE, 131072);
            }
            if (!this.instanceRing.isFailed()) {
                instTarget = this.instanceRing.acquireSlice(instBytes);
                if (instTarget != null) {
                    usingInstRing = true;
                    sliceBaseInstance = this.instanceRing.getCurrentSliceOffset() / INSTANCE_STRIDE;
                }
            }
            if (useIndirect) {
                if (this.indirectRing == null) {
                    this.indirectRing = new PersistentRingBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, CMD_STRIDE, 16384);
                }
                if (!this.indirectRing.isFailed()) {
                    cmdTarget = this.indirectRing.acquireSlice(cmdBytes);
                    if (cmdTarget != null) {
                        usingCmdRing = true;
                        indirectBaseOffset = this.indirectRing.getCurrentSliceOffset();
                    }
                }
            }
        }

        if (!usingInstRing) {
            if (this.instanceBuf == null || this.instanceBuf.capacity() < instBytes) {
                this.instanceBuf = ByteBuffer.allocateDirect(Math.max(instBytes, 65536)).order(ByteOrder.nativeOrder());
            }
            this.instanceBuf.clear();
            instTarget = this.instanceBuf;
        }
        if (useIndirect && !usingCmdRing) {
            if (this.indirectBuf == null || this.indirectBuf.capacity() < cmdBytes) {
                this.indirectBuf = ByteBuffer.allocateDirect(Math.max(cmdBytes, 4096)).order(ByteOrder.nativeOrder());
            }
            this.indirectBuf.clear();
            cmdTarget = this.indirectBuf;
        }

        java.nio.FloatBuffer instances = instTarget.asFloatBuffer();
        int baseInstance = 0;
        int cmdIndex = 0;

        for (int b = 0, bn = this.activeBuckets.size(); b < bn; b++) {
            Bucket bucket = this.activeBuckets.get(b);
            bucket.commandOffset = cmdIndex * CMD_STRIDE;
            for (int m = 0, mn = bucket.activeMeshes.size(); m < mn; m++) {
                MeshRun run = bucket.activeMeshes.get(m);
                run.baseInstance = baseInstance;
                int count = run.instanceCount;
                instances.put(run.data, 0, count * FLOATS_PER_INSTANCE);
                if (useIndirect) {
                    cmdTarget.putInt(megaVbo.getMeshCount(run.meshId));
                    cmdTarget.putInt(count);
                    cmdTarget.putInt(megaVbo.getMeshFirst(run.meshId));
                    cmdTarget.putInt(sliceBaseInstance + baseInstance);
                }
                baseInstance += count;
                cmdIndex++;
            }
        }
        if (!usingInstRing) {
            this.instanceBuf.limit(instBytes);
        }
        if (useIndirect && !usingCmdRing) {
            this.indirectBuf.flip();
        }

        boolean wasSuspended = GlStateShadowTracker.suspend();
        int prevProg = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        int prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int prevArray = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        int prevIndirect = useIndirect ? GL11.glGetInteger(GL40.GL_DRAW_INDIRECT_BUFFER_BINDING) : 0;
        int prevActiveTex = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        int prevTex0 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        GL13.glActiveTexture(GL13.GL_TEXTURE1);
        int prevTex1 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        boolean prevCull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        boolean prevBlend = GL11.glIsEnabled(GL11.GL_BLEND);

        try {
            int activeInstBufId = usingInstRing ? this.instanceRing.getBufferId() : 0;
            int activeInstRingVer = usingInstRing ? this.instanceRing.getVersion() : -1;
            ensureVao(megaVbo, activeInstBufId, activeInstRingVer, usingCmdRing);

            if (!usingInstRing) {
                GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, this.instanceVboId);
                GL15.glBufferData(GL15.GL_ARRAY_BUFFER, this.instanceBuf.remaining(), GL15.GL_STREAM_DRAW);
                GL15.glBufferSubData(GL15.GL_ARRAY_BUFFER, 0L, this.instanceBuf);
            }

            GL30.glBindVertexArray(this.vaoId);
            if (useIndirect) {
                if (usingCmdRing) {
                    GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, this.indirectRing.getBufferId());
                } else {
                    GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, this.indirectVboId);
                    GL15.glBufferData(GL40.GL_DRAW_INDIRECT_BUFFER, this.indirectBuf.remaining(), GL15.GL_STREAM_DRAW);
                    GL15.glBufferSubData(GL40.GL_DRAW_INDIRECT_BUFFER, 0L, this.indirectBuf);
                }
            }

            if (enableBlend) {
                GlStateManager.enableBlend();
                GlStateManager.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
            } else if (!glint && !blendedTile) {
                GlStateManager.disableBlend();
            }

            InstancedEntityShader shader = InstancedEntityShader.forPass(gui || glint);
            shader.bindFrameUniforms(gui, glint,
                GlStateShadowTracker.getProjection(),
                GlStateShadowTracker.getLight0X(), GlStateShadowTracker.getLight0Y(), GlStateShadowTracker.getLight0Z(),
                GlStateShadowTracker.getLight1X(), GlStateShadowTracker.getLight1Y(), GlStateShadowTracker.getLight1Z(),
                GlStateShadowTracker.isFogEnabled() ? GlStateShadowTracker.getFogMode() : 0,
                GlStateShadowTracker.getFogStart(),
                GlStateShadowTracker.getFogEnd(),
                GlStateShadowTracker.getFogDensity(),
                GlStateShadowTracker.getFogR(), GlStateShadowTracker.getFogG(),
                GlStateShadowTracker.getFogB(), GlStateShadowTracker.getFogA()
            );

            GL13.glActiveTexture(GL13.GL_TEXTURE1);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, GlStateShadowTracker.getLightmapTexId());
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            if (glint) shader.bindGlint();

            for (int b = 0, bn = this.activeBuckets.size(); b < bn; b++) {
                Bucket bucket = this.activeBuckets.get(b);
                if (bucket.activeMeshes.isEmpty()) {
                    continue;
                }
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, bucket.textureId);
                if (bucket.cull) {
                    GlStateManager.enableCull();
                } else {
                    GlStateManager.disableCull();
                }
                shader.setAlphaState(bucket.alphaTest, bucket.alphaRef);
                if (useIndirect) {
                    GL43.glMultiDrawArraysIndirect(GL11.GL_TRIANGLES, indirectBaseOffset + (long) bucket.commandOffset, bucket.activeMeshes.size(), CMD_STRIDE);
                } else {
                    GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, usingInstRing ? this.instanceRing.getBufferId() : this.instanceVboId);
                    for (int m = 0, mn = bucket.activeMeshes.size(); m < mn; m++) {
                        MeshRun run = bucket.activeMeshes.get(m);
                        bindInstanceAttribs((long) (sliceBaseInstance + run.baseInstance) * INSTANCE_STRIDE);
                        GL31.glDrawArraysInstanced(
                            GL11.GL_TRIANGLES,
                            megaVbo.getMeshFirst(run.meshId),
                            megaVbo.getMeshCount(run.meshId),
                            run.instanceCount
                        );
                    }
                }
            }
            if (usingInstRing) {
                this.instanceRing.signalSliceDrawn();
            }
            if (usingCmdRing) {
                this.indirectRing.signalSliceDrawn();
            }
        } finally {
            GL20.glUseProgram(prevProg);
            GL30.glBindVertexArray(prevVao);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, prevArray);
            if (useIndirect) {
                GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, prevIndirect);
            }
            if (prevCull) {
                GlStateManager.enableCull();
            } else {
                GlStateManager.disableCull();
            }
            if (prevBlend) {
                GlStateManager.enableBlend();
            } else {
                GlStateManager.disableBlend();
            }
            GL13.glActiveTexture(GL13.GL_TEXTURE1);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex1);
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex0);
            GL13.glActiveTexture(prevActiveTex);
            GlStateManager.resetColor();
            GlStateShadowTracker.resume(wasSuspended);
            clearFrame();
        }
    }

    private void ensureVao(GeometryMegaVbo megaVbo, int ringInstBufId, int ringVersion, boolean usingCmdRing) {
        if (this.vaoId == 0) {
            this.vaoId = GL30.glGenVertexArrays();
        }
        int instId = ringInstBufId;
        if (instId == 0) {
            if (this.instanceVboId == 0) {
                this.instanceVboId = GL15.glGenBuffers();
            }
            instId = this.instanceVboId;
        }
        if (InstancedEntityShader.isIndirectSupported() && !usingCmdRing && this.indirectVboId == 0) {
            this.indirectVboId = GL15.glGenBuffers();
        }
        if (this.boundMegaVboId == megaVbo.getVboId()
            && this.boundMegaVersion == megaVbo.getVersion()
            && this.boundInstanceBufferId == instId
            && this.boundInstanceRingVersion == ringVersion) {
            return;
        }
        GL30.glBindVertexArray(this.vaoId);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, megaVbo.getVboId());
        GL20.glEnableVertexAttribArray(0);
        GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, GeometryMegaVbo.VERTEX_STRIDE, 0L);
        GL20.glEnableVertexAttribArray(1);
        GL20.glVertexAttribPointer(1, 3, GL11.GL_FLOAT, false, GeometryMegaVbo.VERTEX_STRIDE, 12L);
        GL20.glEnableVertexAttribArray(2);
        GL20.glVertexAttribPointer(2, 2, GL11.GL_FLOAT, false, GeometryMegaVbo.VERTEX_STRIDE, 24L);
        GL20.glEnableVertexAttribArray(3);
        GL20.glVertexAttribPointer(3, 4, GL11.GL_UNSIGNED_BYTE, true, GeometryMegaVbo.VERTEX_STRIDE, 32L);

        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, instId);
        bindInstanceAttribs(0L);
        GL30.glBindVertexArray(0);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        this.boundMegaVboId = megaVbo.getVboId();
        this.boundMegaVersion = megaVbo.getVersion();
        this.boundInstanceBufferId = instId;
        this.boundInstanceRingVersion = ringVersion;
    }

    private static void bindInstanceAttribs(long baseOffset) {
        for (int col = 0; col < 4; col++) {
            int loc = 4 + col;
            GL20.glEnableVertexAttribArray(loc);
            GL20.glVertexAttribPointer(loc, 4, GL11.GL_FLOAT, false, INSTANCE_STRIDE, baseOffset + col * 16L);
            GL33.glVertexAttribDivisor(loc, 1);
        }
        GL20.glEnableVertexAttribArray(8);
        GL20.glVertexAttribPointer(8, 4, GL11.GL_UNSIGNED_BYTE, true, INSTANCE_STRIDE, baseOffset + 64L);
        GL33.glVertexAttribDivisor(8, 1);
        GL20.glEnableVertexAttribArray(10);
        GL20.glVertexAttribPointer(10, 4, GL11.GL_UNSIGNED_BYTE, true, INSTANCE_STRIDE, baseOffset + 68L);
        GL33.glVertexAttribDivisor(10, 1);
        GL20.glEnableVertexAttribArray(9);
        GL20.glVertexAttribPointer(9, 2, GL11.GL_FLOAT, false, INSTANCE_STRIDE, baseOffset + 72L);
        GL33.glVertexAttribDivisor(9, 1);
    }

    public void dispose() {
        clearFrame();
        this.buckets.clear();
        if (this.vaoId != 0) {
            GL30.glDeleteVertexArrays(this.vaoId);
            this.vaoId = 0;
        }
        if (this.instanceVboId != 0) {
            GL15.glDeleteBuffers(this.instanceVboId);
            this.instanceVboId = 0;
        }
        if (this.indirectVboId != 0) {
            GL15.glDeleteBuffers(this.indirectVboId);
            this.indirectVboId = 0;
        }
        if (this.instanceRing != null) {
            this.instanceRing.dispose();
            this.instanceRing = null;
        }
        if (this.indirectRing != null) {
            this.indirectRing.dispose();
            this.indirectRing = null;
        }
        this.boundMegaVboId = 0;
        this.boundMegaVersion = -1;
        this.boundInstanceBufferId = 0;
        this.boundInstanceRingVersion = -1;
    }

    private static final class BucketKey {
        int textureId;
        boolean cull;
        boolean alphaTest;
        int alphaBits;

        void set(int textureId, boolean cull, boolean alphaTest, int alphaBits) {
            this.textureId = textureId;
            this.cull = cull;
            this.alphaTest = alphaTest;
            this.alphaBits = alphaBits;
        }

        @Override
        public int hashCode() {
            int h = textureId;
            h = 31 * h + (cull ? 1 : 0);
            h = 31 * h + (alphaTest ? 1 : 0);
            h = 31 * h + alphaBits;
            return h;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof BucketKey)) {
                return false;
            }
            BucketKey k = (BucketKey) o;
            return textureId == k.textureId && cull == k.cull && alphaTest == k.alphaTest && alphaBits == k.alphaBits;
        }
    }

    private static final class Bucket {
        int commandOffset;
        final int textureId;
        final boolean cull;
        final boolean alphaTest;
        final float alphaRef;
        final MeshRun[] recent = new MeshRun[32];
        final Map<Integer, MeshRun> byMesh = new HashMap<Integer, MeshRun>();
        final List<MeshRun> activeMeshes = new ArrayList<MeshRun>();
        boolean activeThisFrame;
        int totalInstances;

        Bucket(int textureId, boolean cull, boolean alphaTest, float alphaRef) {
            this.textureId = textureId;
            this.cull = cull;
            this.alphaTest = alphaTest;
            this.alphaRef = alphaRef;
        }

        private MeshRun getRun(int meshId) {
            int slot = meshId & (recent.length - 1);
            MeshRun run = recent[slot];
            if (run == null || run.meshId != meshId) {
                Integer key = Integer.valueOf(meshId);
                run = this.byMesh.get(key);
                if (run == null) {
                    run = new MeshRun(meshId);
                    this.byMesh.put(key, run);
                }
                recent[slot] = run;
            }
            if (!run.activeThisFrame) {
                run.activeThisFrame = true;
                this.activeMeshes.add(run);
            }
            return run;
        }

        void append(int meshId, Matrix4f mv, int abgrColor, int abgrOverlay, float blockLight, float skyLight) {
            MeshRun run = getRun(meshId);
            int off = run.instanceCount * FLOATS_PER_INSTANCE;
            if (off + FLOATS_PER_INSTANCE > run.data.length) {
                run.data = Arrays.copyOf(run.data, run.data.length << 1);
            }
            float[] d = run.data;
            d[off] = mv.m00(); d[off + 1] = mv.m01(); d[off + 2] = mv.m02(); d[off + 3] = mv.m03();
            d[off + 4] = mv.m10(); d[off + 5] = mv.m11(); d[off + 6] = mv.m12(); d[off + 7] = mv.m13();
            d[off + 8] = mv.m20(); d[off + 9] = mv.m21(); d[off + 10] = mv.m22(); d[off + 11] = mv.m23();
            d[off + 12] = mv.m30(); d[off + 13] = mv.m31(); d[off + 14] = mv.m32(); d[off + 15] = mv.m33();
            d[off + 16] = Float.intBitsToFloat(abgrColor);
            d[off + 17] = Float.intBitsToFloat(abgrOverlay);
            d[off + 18] = blockLight;
            d[off + 19] = skyLight;
            run.instanceCount++;
            this.totalInstances++;
        }

        /** Pure-Java helper returning the packed overlay int at byte offset 68 (for tests). */
        int getLastOverlayBits(int meshId) {
            MeshRun run = this.byMesh.get(Integer.valueOf(meshId));
            if (run == null || run.instanceCount == 0) {
                return 0;
            }
            return Float.floatToRawIntBits(run.data[(run.instanceCount - 1) * FLOATS_PER_INSTANCE + 17]);
        }

        void appendRaw(int meshId) {
            MeshRun run = getRun(meshId);
            run.instanceCount++;
            this.totalInstances++;
        }

        void resetFrame() {
            for (int i = 0, n = this.activeMeshes.size(); i < n; i++) {
                MeshRun run = this.activeMeshes.get(i);
                run.instanceCount = 0;
                run.activeThisFrame = false;
            }
            this.activeMeshes.clear();
            this.activeThisFrame = false;
            this.totalInstances = 0;
        }
    }

    private static final class MeshRun {
        final int meshId;
        float[] data = new float[8 * FLOATS_PER_INSTANCE];
        int instanceCount;
        int baseInstance;
        boolean activeThisFrame;

        MeshRun(int meshId) {
            this.meshId = meshId;
        }
    }
}
