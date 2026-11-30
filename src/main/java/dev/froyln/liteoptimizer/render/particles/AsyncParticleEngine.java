package dev.froyln.liteoptimizer.render.particles;

import dev.froyln.liteoptimizer.config.Config;
import dev.froyln.liteoptimizer.config.Option;
import me.jellysquid.mods.sodium.client.SodiumClientMod;
import me.jellysquid.mods.sodium.client.render.SodiumWorldRenderer;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleBlockDust;
import net.minecraft.client.particle.ParticleBreaking;
import net.minecraft.client.particle.ParticleBubble;
import net.minecraft.client.particle.ParticleCloud;
import net.minecraft.client.particle.ParticleCrit;
import net.minecraft.client.particle.ParticleDigging;
import net.minecraft.client.particle.ParticleDragonBreath;
import net.minecraft.client.particle.ParticleDrip;
import net.minecraft.client.particle.ParticleEnchantmentTable;
import net.minecraft.client.particle.ParticleEndRod;
import net.minecraft.client.particle.ParticleExplosion;
import net.minecraft.client.particle.ParticleExplosionHuge;
import net.minecraft.client.particle.ParticleExplosionLarge;
import net.minecraft.client.particle.ParticleFallingDust;
import net.minecraft.client.particle.ParticleFirework;
import net.minecraft.client.particle.ParticleFlame;
import net.minecraft.client.particle.ParticleFootStep;
import net.minecraft.client.particle.ParticleHeart;
import net.minecraft.client.particle.ParticleLava;
import net.minecraft.client.particle.ParticleNote;
import net.minecraft.client.particle.ParticlePortal;
import net.minecraft.client.particle.ParticleRain;
import net.minecraft.client.particle.ParticleRedstone;
import net.minecraft.client.particle.ParticleSimpleAnimated;
import net.minecraft.client.particle.ParticleSmokeLarge;
import net.minecraft.client.particle.ParticleSmokeNormal;
import net.minecraft.client.particle.ParticleSnowShovel;
import net.minecraft.client.particle.ParticleSpell;
import net.minecraft.client.particle.ParticleSpit;
import net.minecraft.client.particle.ParticleSplash;
import net.minecraft.client.particle.ParticleSuspend;
import net.minecraft.client.particle.ParticleSuspendedTown;
import net.minecraft.client.particle.ParticleSweepAttack;
import net.minecraft.client.particle.ParticleTotem;
import net.minecraft.client.particle.ParticleWaterWake;
import net.minecraft.client.renderer.ActiveRenderInfo;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.crash.CrashReport;
import net.minecraft.crash.CrashReportCategory;
import net.minecraft.crash.ICrashReportDetail;
import net.minecraft.entity.Entity;
import net.minecraft.util.ReportedException;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;
import org.lwjgl.opengl.GL11;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * AsyncParticles-inspired parallel particle ticking, parallel vertex staging, and smart culling
 * for Minecraft 1.12.2.
 *
 * <p>Parity &amp; safety guarantees:</p>
 * <ul>
 *   <li>Only verified vanilla particle classes whose {@code onUpdate()} never mutates
 *       {@code World}, never accesses {@code World.rand}, and never spawns child particles run on
 *       worker threads; all other vanilla and modded particles tick sequentially on the client
 *       thread in exact original order.</li>
 *   <li>All parallel work synchronizes at a barrier before returning, so {@code WorldClient} is
 *       strictly read-only during parallel execution and queue iteration order is preserved.</li>
 *   <li>Parallel vertex building writes into per-worker {@link BufferBuilder} instances (zero GL
 *       calls off the render thread) and bulk-copies finished bytes in exact original order into
 *       {@link Tessellator}'s buffer for a single {@code Tessellator.draw()} call.</li>
 * </ul>
 */
public final class AsyncParticleEngine {
    private static final int PARALLEL_TICK_THRESHOLD = 128;
    private static final int PARALLEL_RENDER_THRESHOLD = 256;
    private static final int WORKER_BUFFER_INTS = 4096 * 7;

    /** Vanilla particle classes verified to have thread-safe read-only-world {@code onUpdate()}. */
    private static final Set<Class<?>> SAFE_TICK_CLASSES = buildSafeTickClasses();

    /** Vanilla layer 0-2 particle classes verified to only write to {@link BufferBuilder} in {@code renderParticle()}. */
    private static final Set<Class<?>> SAFE_RENDER_CLASSES = buildSafeRenderClasses();

    private static final int WORKER_COUNT = computeWorkerCount();
    private static volatile ExecutorService pool;
    private static volatile BufferBuilder[] workerBuffers;

    /** Reusable scratch array on the client thread to avoid per-tick/per-frame allocations. */
    private static Particle[] scratchParticles = new Particle[512];

    private AsyncParticleEngine() {
    }

    static int computeWorkerCount() {
        int cpus = Runtime.getRuntime().availableProcessors();
        int n = cpus - 2;
        if (n < 1) {
            return 1;
        }
        return n > 4 ? 4 : n;
    }

    private static ExecutorService getPool() {
        ExecutorService exec = pool;
        if (exec != null) {
            return exec;
        }
        synchronized (AsyncParticleEngine.class) {
            exec = pool;
            if (exec == null) {
                final AtomicInteger id = new AtomicInteger(1);
                exec = Executors.newFixedThreadPool(WORKER_COUNT, new ThreadFactory() {
                    @Override
                    public Thread newThread(Runnable r) {
                        Thread t = new Thread(r, "LiteOptimizer-ParticleWorker-" + id.getAndIncrement());
                        t.setDaemon(true);
                        t.setPriority(Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 1));
                        return t;
                    }
                });
                pool = exec;
            }
            return exec;
        }
    }

    private static BufferBuilder[] getWorkerBuffers() {
        BufferBuilder[] bufs = workerBuffers;
        if (bufs != null) {
            return bufs;
        }
        synchronized (AsyncParticleEngine.class) {
            bufs = workerBuffers;
            if (bufs == null) {
                // Slot 0..WORKER_COUNT-1 for background workers (main thread uses Tessellator's buffer or slice 0).
                bufs = new BufferBuilder[WORKER_COUNT];
                for (int i = 0; i < WORKER_COUNT; i++) {
                    bufs[i] = new BufferBuilder(WORKER_BUFFER_INTS);
                }
                workerBuffers = bufs;
            }
            return bufs;
        }
    }

    private static Particle[] ensureScratch(int size) {
        Particle[] arr = scratchParticles;
        if (arr.length < size) {
            int newCap = Math.max(size, arr.length << 1);
            arr = new Particle[newCap];
            scratchParticles = arr;
        }
        return arr;
    }

    /**
     * Ticks a single particle deque, parallelizing verified thread-safe vanilla particles when
     * the queue is large enough and preserving exact vanilla queue order and crash reporting.
     */
    public static void tickParticleQueue(ArrayDeque<Particle> queue) {
        int count = queue.size();
        if (count == 0) {
            return;
        }

        if (count < PARALLEL_TICK_THRESHOLD || WORKER_COUNT <= 1) {
            Iterator<Particle> it = queue.iterator();
            while (it.hasNext()) {
                Particle p = it.next();
                tickSingleParticle(p);
                if (!p.isAlive()) {
                    it.remove();
                }
            }
            return;
        }

        final Particle[] arr = ensureScratch(count);
        int idx = 0;
        boolean hasUnsafe = false;
        for (Particle p : queue) {
            arr[idx++] = p;
            if (!SAFE_TICK_CLASSES.contains(p.getClass())) {
                hasUnsafe = true;
            }
        }

        int totalSlices = Math.min(WORKER_COUNT + 1, Math.max(1, count / 64));
        int bgSlices = totalSlices - 1;
        final int chunkSize = (count + totalSlices - 1) / totalSlices;

        final AtomicReference<Throwable> firstError = new AtomicReference<Throwable>();
        final AtomicReference<Particle> failedParticle = new AtomicReference<Particle>();

        if (bgSlices > 0) {
            ExecutorService exec = getPool();
            final CountDownLatch latch = new CountDownLatch(bgSlices);
            for (int s = 1; s < totalSlices; s++) {
                final int start = s * chunkSize;
                final int end = Math.min(count, start + chunkSize);
                if (start >= end) {
                    latch.countDown();
                    continue;
                }
                exec.execute(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            for (int i = start; i < end; i++) {
                                Particle p = arr[i];
                                if (SAFE_TICK_CLASSES.contains(p.getClass())) {
                                    try {
                                        p.onUpdate();
                                    } catch (Throwable t) {
                                        if (firstError.compareAndSet(null, t)) {
                                            failedParticle.set(p);
                                        }
                                        return;
                                    }
                                }
                            }
                        } finally {
                            latch.countDown();
                        }
                    }
                });
            }

            // Main thread executes slice 0 in parallel with background workers.
            int mainEnd = Math.min(count, chunkSize);
            for (int i = 0; i < mainEnd; i++) {
                Particle p = arr[i];
                if (SAFE_TICK_CLASSES.contains(p.getClass())) {
                    try {
                        p.onUpdate();
                    } catch (Throwable t) {
                        if (firstError.compareAndSet(null, t)) {
                            failedParticle.set(p);
                        }
                        break;
                    }
                }
            }

            awaitUninterruptibly(latch);
        } else {
            for (int i = 0; i < count; i++) {
                Particle p = arr[i];
                if (SAFE_TICK_CLASSES.contains(p.getClass())) {
                    tickSingleParticle(p);
                }
            }
        }

        Throwable err = firstError.get();
        if (err != null) {
            clearScratchRefs(arr, count);
            throw makeTickCrash(failedParticle.get(), err);
        }

        // Tick non-whitelisted (modded or world-spawning) particles sequentially on the main thread
        // in exact original order so spawn order and world side effects stay bit-identical.
        if (hasUnsafe) {
            for (int i = 0; i < count; i++) {
                Particle p = arr[i];
                if (!SAFE_TICK_CLASSES.contains(p.getClass())) {
                    try {
                        p.onUpdate();
                    } catch (Throwable t) {
                        clearScratchRefs(arr, count);
                        throw makeTickCrash(p, t);
                    }
                }
            }
        }

        // Rebuild deque preserving exact vanilla iteration order.
        queue.clear();
        for (int i = 0; i < count; i++) {
            Particle p = arr[i];
            arr[i] = null;
            if (p.isAlive()) {
                queue.add(p);
            }
        }
    }

    /**
     * Renders layers 0-2 of {@code ParticleManager} with per-frame light caching, frustum +
     * Sodium chunk-section occlusion culling, zero-allocation quad writing, and parallel vertex
     * staging for dense particle layers.
     */
    public static void renderParticles(
            World world,
            ArrayDeque<Particle>[][] fxLayers,
            TextureManager textureManager,
            ResourceLocation particleTextures,
            Entity entityIn,
            float partialTicks) {

        final float rotX = ActiveRenderInfo.getRotationX();
        final float rotZ = ActiveRenderInfo.getRotationZ();
        final float rotYZ = ActiveRenderInfo.getRotationYZ();
        final float rotXY = ActiveRenderInfo.getRotationXY();
        final float rotXZ = ActiveRenderInfo.getRotationXZ();

        Particle.interpPosX = entityIn.lastTickPosX + (entityIn.posX - entityIn.lastTickPosX) * (double) partialTicks;
        Particle.interpPosY = entityIn.lastTickPosY + (entityIn.posY - entityIn.lastTickPosY) * (double) partialTicks;
        Particle.interpPosZ = entityIn.lastTickPosZ + (entityIn.posZ - entityIn.lastTickPosZ) * (double) partialTicks;
        Particle.cameraViewDir = entityIn.getLook(partialTicks);

        GlStateManager.enableBlend();
        GlStateManager.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        GlStateManager.alphaFunc(516, 0.003921569F);

        SodiumWorldRenderer sodiumRenderer = null;
        Frustum frustum = null;
        boolean useChunkCulling = false;
        if (Config.isActive(Option.SODIUM)) {
            SodiumWorldRenderer swr = SodiumWorldRenderer.getInstanceNullable();
            if (swr != null && SodiumClientMod.options().advanced.useParticleCulling) {
                sodiumRenderer = swr;
                frustum = swr.getFrustum();
                useChunkCulling = true;
            }
        }

        ParticleLightCache.beginPass(world);
        final int frameId = ParticleLightCache.currentFrameId();
        try {
            Tessellator tessellator = Tessellator.getInstance();
            BufferBuilder mainBuffer = tessellator.getBuffer();

            for (int layer = 0; layer < 3; layer++) {
                for (int depth = 0; depth < 2; depth++) {
                    ArrayDeque<Particle> queue = fxLayers[layer][depth];
                    if (queue.isEmpty()) {
                        continue;
                    }

                    switch (depth) {
                        case 0:
                            GlStateManager.depthMask(false);
                            break;
                        case 1:
                            GlStateManager.depthMask(true);
                            break;
                        default:
                            break;
                    }

                    switch (layer) {
                        case 0:
                        default:
                            textureManager.bindTexture(particleTextures);
                            break;
                        case 1:
                            textureManager.bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
                            break;
                    }

                    GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
                    mainBuffer.begin(GL11.GL_QUADS, DefaultVertexFormats.PARTICLE_POSITION_TEX_COLOR_LMAP);

                    int count = queue.size();
                    if (count >= PARALLEL_RENDER_THRESHOLD && WORKER_COUNT > 1) {
                        renderLayerParallelOrFallback(
                                world, frameId, queue, count, layer, mainBuffer,
                                entityIn, partialTicks, rotX, rotXZ, rotZ, rotYZ, rotXY,
                                frustum, sodiumRenderer, useChunkCulling);
                    } else {
                        renderLayerSequential(
                                queue, layer, mainBuffer,
                                entityIn, partialTicks, rotX, rotXZ, rotZ, rotYZ, rotXY,
                                frustum, sodiumRenderer, useChunkCulling);
                    }

                    tessellator.draw();
                }
            }
        } finally {
            ParticleLightCache.endPass();
            GlStateManager.depthMask(true);
            GlStateManager.disableBlend();
            GlStateManager.alphaFunc(516, 0.1F);
        }
    }

    private static void renderLayerSequential(
            ArrayDeque<Particle> queue,
            int layer,
            BufferBuilder buffer,
            Entity entityIn,
            float partialTicks,
            float rotX, float rotXZ, float rotZ, float rotYZ, float rotXY,
            Frustum frustum,
            SodiumWorldRenderer sodiumRenderer,
            boolean useChunkCulling) {

        for (Particle particle : queue) {
            if (!isParticleVisible(particle, frustum, sodiumRenderer, useChunkCulling)) {
                continue;
            }
            try {
                particle.renderParticle(buffer, entityIn, partialTicks, rotX, rotXZ, rotZ, rotYZ, rotXY);
            } catch (Throwable t) {
                throw makeRenderCrash(particle, layer, t);
            }
        }
    }

    private static void renderLayerParallelOrFallback(
            final World world,
            final int frameId,
            ArrayDeque<Particle> queue,
            int count,
            final int layer,
            BufferBuilder mainBuffer,
            final Entity entityIn,
            final float partialTicks,
            final float rotX, final float rotXZ, final float rotZ, final float rotYZ, final float rotXY,
            final Frustum frustum,
            final SodiumWorldRenderer sodiumRenderer,
            final boolean useChunkCulling) {

        final Particle[] arr = ensureScratch(count);
        int idx = 0;
        boolean allSafe = true;
        for (Particle p : queue) {
            arr[idx++] = p;
            if (!SAFE_RENDER_CLASSES.contains(p.getClass())) {
                allSafe = false;
            }
        }

        if (!allSafe) {
            try {
                for (int i = 0; i < count; i++) {
                    Particle p = arr[i];
                    if (!isParticleVisible(p, frustum, sodiumRenderer, useChunkCulling)) {
                        continue;
                    }
                    try {
                        p.renderParticle(mainBuffer, entityIn, partialTicks, rotX, rotXZ, rotZ, rotYZ, rotXY);
                    } catch (Throwable t) {
                        throw makeRenderCrash(p, layer, t);
                    }
                }
            } finally {
                clearScratchRefs(arr, count);
            }
            return;
        }

        int totalSlices = Math.min(WORKER_COUNT + 1, Math.max(1, count / 128));
        int bgSlices = totalSlices - 1;
        final int chunkSize = (count + totalSlices - 1) / totalSlices;
        final BufferBuilder[] bufs = getWorkerBuffers();

        final AtomicReference<Throwable> firstError = new AtomicReference<Throwable>();
        final AtomicReference<Particle> failedParticle = new AtomicReference<Particle>();

        if (bgSlices > 0) {
            ExecutorService exec = getPool();
            final CountDownLatch latch = new CountDownLatch(bgSlices);
            for (int s = 1; s < totalSlices; s++) {
                final int sliceIdx = s - 1;
                final int start = s * chunkSize;
                final int end = Math.min(count, start + chunkSize);
                final BufferBuilder workerBuf = bufs[sliceIdx];
                if (start >= end) {
                    workerBuf.begin(GL11.GL_QUADS, DefaultVertexFormats.PARTICLE_POSITION_TEX_COLOR_LMAP);
                    workerBuf.finishDrawing();
                    latch.countDown();
                    continue;
                }
                exec.execute(new Runnable() {
                    @Override
                    public void run() {
                        boolean begun = false;
                        try {
                            ParticleLightCache.syncWorker(world, frameId);
                            workerBuf.begin(GL11.GL_QUADS, DefaultVertexFormats.PARTICLE_POSITION_TEX_COLOR_LMAP);
                            begun = true;
                            for (int i = start; i < end; i++) {
                                Particle p = arr[i];
                                if (!isParticleVisible(p, frustum, sodiumRenderer, useChunkCulling)) {
                                    continue;
                                }
                                try {
                                    p.renderParticle(workerBuf, entityIn, partialTicks, rotX, rotXZ, rotZ, rotYZ, rotXY);
                                } catch (Throwable t) {
                                    if (firstError.compareAndSet(null, t)) {
                                        failedParticle.set(p);
                                    }
                                    break;
                                }
                            }
                        } finally {
                            if (begun) {
                                workerBuf.finishDrawing();
                            }
                            latch.countDown();
                        }
                    }
                });
            }

            // Main thread writes slice 0 directly into mainBuffer (zero extra copy for slice 0).
            int mainEnd = Math.min(count, chunkSize);
            for (int i = 0; i < mainEnd; i++) {
                Particle p = arr[i];
                if (!isParticleVisible(p, frustum, sodiumRenderer, useChunkCulling)) {
                    continue;
                }
                try {
                    p.renderParticle(mainBuffer, entityIn, partialTicks, rotX, rotXZ, rotZ, rotYZ, rotXY);
                } catch (Throwable t) {
                    if (firstError.compareAndSet(null, t)) {
                        failedParticle.set(p);
                    }
                    break;
                }
            }

            awaitUninterruptibly(latch);
        } else {
            for (int i = 0; i < count; i++) {
                Particle p = arr[i];
                if (!isParticleVisible(p, frustum, sodiumRenderer, useChunkCulling)) {
                    continue;
                }
                try {
                    p.renderParticle(mainBuffer, entityIn, partialTicks, rotX, rotXZ, rotZ, rotYZ, rotXY);
                } catch (Throwable t) {
                    clearScratchRefs(arr, count);
                    throw makeRenderCrash(p, layer, t);
                }
            }
            clearScratchRefs(arr, count);
            return;
        }

        clearScratchRefs(arr, count);

        Throwable err = firstError.get();
        if (err != null) {
            throw makeRenderCrash(failedParticle.get(), layer, err);
        }

        // Bulk-copy worker slices 1..totalSlices-1 into mainBuffer in exact original order.
        for (int s = 1; s < totalSlices; s++) {
            BufferBuilder workerBuf = bufs[s - 1];
            ParticleQuadWriter.appendBuffer(mainBuffer, workerBuf);
            workerBuf.reset();
        }
    }

    static boolean isParticleVisible(
            Particle particle,
            Frustum frustum,
            SodiumWorldRenderer sodiumRenderer,
            boolean useChunkCulling) {
        if (frustum == null && !useChunkCulling) {
            return true;
        }
        AxisAlignedBB box = particle.getBoundingBox();
        if (frustum != null) {
            if (!frustum.isBoxInFrustum(
                    box.minX - 1.0D, box.minY - 1.0D, box.minZ - 1.0D,
                    box.maxX + 1.0D, box.maxY + 1.0D, box.maxZ + 1.0D)) {
                return false;
            }
        }
        if (useChunkCulling && sodiumRenderer != null && box.maxY >= 0.5D && box.minY <= 255.5D) {
            int minX = MathHelper.floor(box.minX - 0.5D) >> 4;
            int minY = MathHelper.floor(box.minY - 0.5D) >> 4;
            int minZ = MathHelper.floor(box.minZ - 0.5D) >> 4;
            int maxX = MathHelper.floor(box.maxX + 0.5D) >> 4;
            int maxY = MathHelper.floor(box.maxY + 0.5D) >> 4;
            int maxZ = MathHelper.floor(box.maxZ + 0.5D) >> 4;

            if (minX == maxX && minY == maxY && minZ == maxZ) {
                return sodiumRenderer.isChunkVisible(minX, minY, minZ);
            }
            for (int x = minX; x <= maxX; x++) {
                for (int z = minZ; z <= maxZ; z++) {
                    for (int y = minY; y <= maxY; y++) {
                        if (sodiumRenderer.isChunkVisible(x, y, z)) {
                            return true;
                        }
                    }
                }
            }
            return false;
        }
        return true;
    }

    private static void tickSingleParticle(Particle particle) {
        try {
            particle.onUpdate();
        } catch (Throwable t) {
            throw makeTickCrash(particle, t);
        }
    }

    private static ReportedException makeTickCrash(final Particle particle, Throwable cause) {
        CrashReport report = CrashReport.makeCrashReport(cause, "Ticking Particle");
        CrashReportCategory cat = report.makeCategory("Particle being ticked");
        final int layer = particle.getFXLayer();
        cat.addDetail("Particle", new ICrashReportDetail<String>() {
            @Override
            public String call() {
                return particle.toString();
            }
        });
        cat.addDetail("Particle Type", new ICrashReportDetail<String>() {
            @Override
            public String call() {
                return describeLayer(layer);
            }
        });
        return new ReportedException(report);
    }

    private static ReportedException makeRenderCrash(final Particle particle, final int layer, Throwable cause) {
        CrashReport report = CrashReport.makeCrashReport(cause, "Rendering Particle");
        CrashReportCategory cat = report.makeCategory("Particle being rendered");
        cat.addDetail("Particle", new ICrashReportDetail<String>() {
            @Override
            public String call() {
                return particle.toString();
            }
        });
        cat.addDetail("Particle Type", new ICrashReportDetail<String>() {
            @Override
            public String call() {
                return describeLayer(layer);
            }
        });
        return new ReportedException(report);
    }

    private static String describeLayer(int layer) {
        if (layer == 0) return "MISC_TEXTURE";
        if (layer == 1) return "TERRAIN_TEXTURE";
        if (layer == 3) return "ENTITY_PARTICLE_TEXTURE";
        return "Unknown - " + layer;
    }

    private static void clearScratchRefs(Particle[] arr, int count) {
        for (int i = 0; i < count; i++) {
            arr[i] = null;
        }
    }

    private static void awaitUninterruptibly(CountDownLatch latch) {
        boolean interrupted = false;
        while (true) {
            try {
                latch.await();
                break;
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static Set<Class<?>> buildSafeTickClasses() {
        Set<Class<?>> set = Collections.newSetFromMap(new IdentityHashMap<Class<?>, Boolean>());
        set.add(Particle.class);
        set.add(ParticleBlockDust.class);
        set.add(ParticleBreaking.class);
        set.add(ParticleBubble.class);
        set.add(ParticleCrit.class);
        set.add(ParticleDigging.class);
        set.add(ParticleDragonBreath.class);
        set.add(ParticleEnchantmentTable.class);
        set.add(ParticleEndRod.class);
        set.add(ParticleExplosion.class);
        set.add(ParticleExplosionLarge.class);
        set.add(ParticleFallingDust.class);
        set.add(ParticleFirework.Overlay.class);
        set.add(ParticleFlame.class);
        set.add(ParticleFootStep.class);
        set.add(ParticleHeart.class);
        set.add(ParticleNote.class);
        set.add(ParticlePortal.class);
        set.add(ParticleRain.class);
        set.add(ParticleRedstone.class);
        set.add(ParticleSimpleAnimated.class);
        set.add(ParticleSmokeLarge.class);
        set.add(ParticleSmokeNormal.class);
        set.add(ParticleSnowShovel.class);
        set.add(ParticleSpell.class);
        set.add(ParticleSpit.class);
        set.add(ParticleSplash.class);
        set.add(ParticleSuspend.class);
        set.add(ParticleSuspendedTown.class);
        set.add(ParticleSweepAttack.class);
        set.add(ParticleTotem.class);
        set.add(ParticleWaterWake.class);
        return set;
    }

    private static Set<Class<?>> buildSafeRenderClasses() {
        Set<Class<?>> set = Collections.newSetFromMap(new IdentityHashMap<Class<?>, Boolean>());
        set.add(Particle.class);
        set.add(ParticleBlockDust.class);
        set.add(ParticleBreaking.class);
        set.add(ParticleBubble.class);
        set.add(ParticleCloud.class);
        set.add(ParticleCrit.class);
        set.add(ParticleDigging.class);
        set.add(ParticleDragonBreath.class);
        set.add(ParticleDrip.class);
        set.add(ParticleEnchantmentTable.class);
        set.add(ParticleEndRod.class);
        set.add(ParticleExplosion.class);
        set.add(ParticleExplosionHuge.class);
        set.add(ParticleFallingDust.class);
        set.add(ParticleFirework.Overlay.class);
        set.add(ParticleFirework.Spark.class);
        set.add(ParticleFirework.Starter.class);
        set.add(ParticleFlame.class);
        set.add(ParticleHeart.class);
        set.add(ParticleLava.class);
        set.add(ParticleNote.class);
        set.add(ParticlePortal.class);
        set.add(ParticleRain.class);
        set.add(ParticleRedstone.class);
        set.add(ParticleSimpleAnimated.class);
        set.add(ParticleSmokeLarge.class);
        set.add(ParticleSmokeNormal.class);
        set.add(ParticleSnowShovel.class);
        set.add(ParticleSpell.class);
        set.add(ParticleSpit.class);
        set.add(ParticleSplash.class);
        set.add(ParticleSuspend.class);
        set.add(ParticleSuspendedTown.class);
        set.add(ParticleTotem.class);
        set.add(ParticleWaterWake.class);
        return set;
    }
}
