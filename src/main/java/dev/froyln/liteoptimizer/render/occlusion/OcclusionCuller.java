package dev.froyln.liteoptimizer.render.occlusion;

import java.lang.reflect.Method;
import java.util.List;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.ActiveRenderInfo;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.entity.Entity;
import net.minecraft.entity.boss.EntityDragon;
import net.minecraft.entity.boss.EntityWither;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityBanner;
import net.minecraft.tileentity.TileEntityBeacon;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.tileentity.TileEntityEndGateway;
import net.minecraft.tileentity.TileEntityPiston;
import net.minecraft.tileentity.TileEntityShulkerBox;
import net.minecraft.tileentity.TileEntityStructure;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import dev.froyln.liteoptimizer.config.Config;
import dev.froyln.liteoptimizer.config.Option;
import me.jellysquid.mods.sodium.client.render.SodiumWorldRenderer;

/**
 * Asynchronous 3D DDA occlusion culler for entities and tile entities.
 *
 * <p>Builds compact section opacity bitmasks incrementally on the main thread (max 8 sections per
 * frame), publishes immutable candidate snapshots to a single low-priority daemon thread, and
 * strictly fails open on uncached sections, shadow passes, close targets, large/boss entities,
 * players, glowing/named entities, spectators, block invalidations, or camera movement.
 */
public final class OcclusionCuller {
    private static final long MIN_PUBLISH_INTERVAL_NANOS = 20_000_000L;
    private static final double FORCE_PUBLISH_MOVE_SQ = 0.35D * 0.35D;
    private static final double MAX_STALE_CAM_MOVE_SQ = 1.5D * 1.5D;
    private static final double MIN_CULL_DIST_SQ = 16.0D;
    private static final double MAX_CULL_DIST_SQ = 128.0D * 128.0D;
    private static final double MAX_ENTITY_BOX_SPAN = 8.0D;
    private static final int MAX_SECTIONS_PER_FRAME = 8;

    private static final SectionOpacityCache CACHE = new SectionOpacityCache();
    private static final Object WORKER_LOCK = new Object();

    private static final Method KORIS_SHADOW_CHECK = findKorisShadowCheck();

    private static boolean workerStarted;
    private static boolean workerBusy;
    private static JobSnapshot pendingJob;

    private static volatile long currentWorldEpoch;
    private static volatile long invalidationEpoch;
    private static volatile ResultSnapshot latestResult;

    private static boolean frameBypass = true;
    private static double frameCamX;
    private static double frameCamY;
    private static double frameCamZ;
    private static double lastPublishCamX;
    private static double lastPublishCamY;
    private static double lastPublishCamZ;
    private static long lastPublishNanos;

    private OcclusionCuller() {
    }

    private static Method findKorisShadowCheck() {
        try {
            Class<?> cls = Class.forName("dev.froyln.koris.render.ShadowDepthPass", false,
                    OcclusionCuller.class.getClassLoader());
            return cls.getMethod("isRenderingShadow");
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean isKorisShadowPass() {
        Method m = KORIS_SHADOW_CHECK;
        if (m == null) {
            return false;
        }
        try {
            return Boolean.TRUE.equals(m.invoke(null));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void ensureWorkerStarted() {
        synchronized (WORKER_LOCK) {
            if (workerStarted) {
                return;
            }
            workerStarted = true;
            Thread t = new Thread(new Worker(), "LiteOptimizer Occlusion Culler");
            t.setDaemon(true);
            t.setPriority(Math.min(Thread.NORM_PRIORITY, Thread.MIN_PRIORITY + 1));
            t.start();
        }
    }

    public static void beginFrame(Minecraft mc, WorldClient world, Entity viewEntity, float partialTicks) {
        if (!Config.isActive(Option.OCCLUSION_CULLING) || mc == null || world == null || viewEntity == null
                || (mc.player != null && mc.player.isSpectator()) || isKorisShadowPass()) {
            frameBypass = true;
            return;
        }

        Vec3d eyePos = viewEntity.getPositionEyes(partialTicks);
        Vec3d camOffset = ActiveRenderInfo.projectViewFromEntity(viewEntity, partialTicks);
        // ActiveRenderInfo.projectViewFromEntity already returns the world-space camera position in 1.12.2
        double cx = camOffset != null ? camOffset.x : eyePos.x;
        double cy = camOffset != null ? camOffset.y : eyePos.y;
        double cz = camOffset != null ? camOffset.z : eyePos.z;

        frameBypass = false;
        frameCamX = cx;
        frameCamY = cy;
        frameCamZ = cz;

        int sectionBudget = MAX_SECTIONS_PER_FRAME;
        if (CACHE.ensureSection(world, MathHelper.floor(cx) >> 4, MathHelper.floor(cy) >> 4, MathHelper.floor(cz) >> 4)) {
            sectionBudget--;
        }

        long now = System.nanoTime();
        double mdx = cx - lastPublishCamX;
        double mdy = cy - lastPublishCamY;
        double mdz = cz - lastPublishCamZ;
        boolean moved = mdx * mdx + mdy * mdy + mdz * mdz > FORCE_PUBLISH_MOVE_SQ;
        if (!moved && (now - lastPublishNanos) < MIN_PUBLISH_INTERVAL_NANOS) {
            return;
        }

        synchronized (WORKER_LOCK) {
            if (workerBusy || pendingJob != null) {
                return;
            }
        }

        JobSnapshot job = buildSnapshot(mc, world, viewEntity, cx, cy, cz, sectionBudget, currentWorldEpoch, invalidationEpoch);
        lastPublishNanos = now;
        lastPublishCamX = cx;
        lastPublishCamY = cy;
        lastPublishCamZ = cz;

        if (job == null) {
            // Nothing left to test: an old result would keep hiding what has since come close.
            latestResult = null;
            return;
        }
        ensureWorkerStarted();
        synchronized (WORKER_LOCK) {
            pendingJob = job;
            WORKER_LOCK.notifyAll();
        }
    }

    private static JobSnapshot buildSnapshot(Minecraft mc, WorldClient world, Entity viewEntity,
                                             double camX, double camY, double camZ, int sectionBudget,
                                             long worldEpoch, long invEpoch) {
        int remainingBudget = sectionBudget;

        List<Entity> loadedEntities = world.loadedEntityList;
        int maxEntities = loadedEntities.size();
        int[] eIds = maxEntities > 0 ? new int[maxEntities] : new int[0];
        double[] eBoxes = maxEntities > 0 ? new double[maxEntities * 6] : new double[0];
        int eCount = 0;

        EntityPlayer localPlayer = mc.player;
        for (int i = 0; i < maxEntities; i++) {
            Entity entity = loadedEntities.get(i);
            if (entity == null || entity == viewEntity || entity instanceof EntityPlayer
                    || entity.isGlowing() || entity.hasCustomName() || entity.ignoreFrustumCheck
                    || entity instanceof EntityDragon || entity instanceof EntityWither
                    || entity.getParts() != null
                    || (localPlayer != null && entity.isRidingOrBeingRiddenBy(localPlayer))) {
                continue;
            }
            AxisAlignedBB bb = entity.getRenderBoundingBox();
            if (bb == null) {
                continue;
            }
            double spanX = bb.maxX - bb.minX;
            double spanY = bb.maxY - bb.minY;
            double spanZ = bb.maxZ - bb.minZ;
            if (spanX > MAX_ENTITY_BOX_SPAN || spanY > MAX_ENTITY_BOX_SPAN || spanZ > MAX_ENTITY_BOX_SPAN) {
                continue;
            }
            double mx = (bb.minX + bb.maxX) * 0.5D;
            double my = (bb.minY + bb.maxY) * 0.5D;
            double mz = (bb.minZ + bb.maxZ) * 0.5D;
            double ddx = mx - camX;
            double ddy = my - camY;
            double ddz = mz - camZ;
            double distSq = ddx * ddx + ddy * ddy + ddz * ddz;
            if (distSq < MIN_CULL_DIST_SQ || distSq > MAX_CULL_DIST_SQ) {
                continue;
            }
            if (remainingBudget > 0) {
                if (CACHE.ensureSection(world, MathHelper.floor(mx) >> 4, MathHelper.floor(my) >> 4, MathHelper.floor(mz) >> 4)) {
                    remainingBudget--;
                }
                if (remainingBudget > 0) {
                    double hx = (camX + mx) * 0.5D;
                    double hy = (camY + my) * 0.5D;
                    double hz = (camZ + mz) * 0.5D;
                    if (CACHE.ensureSection(world, MathHelper.floor(hx) >> 4, MathHelper.floor(hy) >> 4, MathHelper.floor(hz) >> 4)) {
                        remainingBudget--;
                    }
                }
            }
            eIds[eCount] = entity.getEntityId();
            int off = eCount * 6;
            eBoxes[off] = bb.minX;
            eBoxes[off + 1] = bb.minY;
            eBoxes[off + 2] = bb.minZ;
            eBoxes[off + 3] = bb.maxX;
            eBoxes[off + 4] = bb.maxY;
            eBoxes[off + 5] = bb.maxZ;
            eCount++;
        }

        List<TileEntity> loadedTEs = world.loadedTileEntityList;
        int maxTEs = loadedTEs.size();
        long[] tPos = maxTEs > 0 ? new long[maxTEs] : new long[0];
        double[] tBoxes = maxTEs > 0 ? new double[maxTEs * 6] : new double[0];
        int tCount = 0;

        TileEntityRendererDispatcher dispatcher = TileEntityRendererDispatcher.instance;
        for (int i = 0; i < maxTEs; i++) {
            TileEntity te = loadedTEs.get(i);
            if (te == null || te.isInvalid()
                    || te instanceof TileEntityBeacon
                    || te instanceof TileEntityEndGateway
                    || te instanceof TileEntityStructure) {
                continue;
            }
            TileEntitySpecialRenderer<TileEntity> renderer = dispatcher.getRenderer(te);
            if (renderer == null || renderer.isGlobalRenderer(te)) {
                continue;
            }
            BlockPos pos = te.getPos();
            double bx = pos.getX();
            double by = pos.getY();
            double bz = pos.getZ();
            double ddx = (bx + 0.5D) - camX;
            double ddy = (by + 0.5D) - camY;
            double ddz = (bz + 0.5D) - camZ;
            double distSq = ddx * ddx + ddy * ddy + ddz * ddz;
            if (distSq < MIN_CULL_DIST_SQ || distSq > MAX_CULL_DIST_SQ) {
                continue;
            }
            if (remainingBudget > 0) {
                if (CACHE.ensureSection(world, pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4)) {
                    remainingBudget--;
                }
                if (remainingBudget > 0) {
                    double hx = (camX + bx + 0.5D) * 0.5D;
                    double hy = (camY + by + 0.5D) * 0.5D;
                    double hz = (camZ + bz + 0.5D) * 0.5D;
                    if (CACHE.ensureSection(world, MathHelper.floor(hx) >> 4, MathHelper.floor(hy) >> 4, MathHelper.floor(hz) >> 4)) {
                        remainingBudget--;
                    }
                }
            }
            tPos[tCount] = pos.toLong();
            int off = tCount * 6;
            tBoxes[off] = bx;
            tBoxes[off + 1] = by;
            tBoxes[off + 2] = bz;
            tBoxes[off + 3] = bx + 1.0D;
            tBoxes[off + 4] = by + 1.0D;
            tBoxes[off + 5] = bz + 1.0D;
            growToModel(te, tBoxes, off);
            tCount++;
        }

        if (eCount == 0 && tCount == 0) {
            return null;
        }
        return new JobSnapshot(worldEpoch, invEpoch, camX, camY, camZ, eIds, eBoxes, eCount, tPos, tBoxes, tCount);
    }

    /** Extends the block's box over the neighbouring blocks its model is drawn into. */
    private static void growToModel(TileEntity te, double[] boxes, int off) {
        if (te instanceof TileEntityChest) {
            // The half with a positive neighbour draws both halves.
            TileEntityChest chest = (TileEntityChest) te;
            if (chest.adjacentChestXPos != null) {
                boxes[off + 3] += 1.0D;
            }
            if (chest.adjacentChestZPos != null) {
                boxes[off + 5] += 1.0D;
            }
        } else if (te instanceof TileEntityBanner) {
            // Standing banners reach a block up, wall banners hang a block down.
            boxes[off + 1] -= 1.0D;
            boxes[off + 4] += 1.0D;
        } else if (te instanceof TileEntityPiston
                || te instanceof TileEntityShulkerBox && ((TileEntityShulkerBox) te).getProgress(1.0F) > 0.0F) {
            for (int axis = 0; axis < 3; axis++) {
                boxes[off + axis] -= 1.0D;
                boxes[off + axis + 3] += 1.0D;
            }
        }
    }

    public static boolean isEntityOccluded(Entity entity) {
        if (frameBypass || entity == null || isKorisShadowPass()) {
            return false;
        }
        if (entity instanceof EntityPlayer || entity.isGlowing() || entity.hasCustomName()
                || entity.ignoreFrustumCheck || entity instanceof EntityDragon
                || entity instanceof EntityWither || entity.getParts() != null) {
            return false;
        }
        Minecraft mc = Minecraft.getMinecraft();
        if (mc != null && mc.player != null && entity.isRidingOrBeingRiddenBy(mc.player)) {
            return false;
        }
        if (isEntityGraphOccluded(entity)) {
            return true;
        }
        ResultSnapshot res = latestResult;
        if (res == null || res.worldEpoch != currentWorldEpoch || res.invalidationEpoch != invalidationEpoch) {
            return false;
        }
        double dx = frameCamX - res.camX;
        double dy = frameCamY - res.camY;
        double dz = frameCamZ - res.camZ;
        if (dx * dx + dy * dy + dz * dz > MAX_STALE_CAM_MOVE_SQ) {
            return false;
        }
        return res.culledEntities.contains(entity.getEntityId());
    }

    private static boolean isEntityGraphOccluded(Entity entity) {
        SodiumWorldRenderer sodium = SodiumWorldRenderer.getInstanceNullable();
        if (sodium == null) {
            return false;
        }
        AxisAlignedBB bb = entity.getRenderBoundingBox();
        if (bb == null || bb.maxY < 0.5D || bb.minY > 255.5D) {
            return false;
        }
        if (Double.isInfinite(bb.minX) || Double.isInfinite(bb.minY) || Double.isInfinite(bb.minZ)
                || Double.isInfinite(bb.maxX) || Double.isInfinite(bb.maxY) || Double.isInfinite(bb.maxZ)) {
            return false;
        }
        if ((bb.maxX - bb.minX) > MAX_ENTITY_BOX_SPAN
                || (bb.maxY - bb.minY) > MAX_ENTITY_BOX_SPAN
                || (bb.maxZ - bb.minZ) > MAX_ENTITY_BOX_SPAN) {
            return false;
        }
        double mx = (bb.minX + bb.maxX) * 0.5D - frameCamX;
        double my = (bb.minY + bb.maxY) * 0.5D - frameCamY;
        double mz = (bb.minZ + bb.maxZ) * 0.5D - frameCamZ;
        if (mx * mx + my * my + mz * mz < MIN_CULL_DIST_SQ) {
            return false;
        }
        int minX = MathHelper.floor(bb.minX - 0.5D) >> 4;
        int minY = MathHelper.floor(bb.minY - 0.5D) >> 4;
        int minZ = MathHelper.floor(bb.minZ - 0.5D) >> 4;
        int maxX = MathHelper.floor(bb.maxX + 0.5D) >> 4;
        int maxY = MathHelper.floor(bb.maxY + 0.5D) >> 4;
        int maxZ = MathHelper.floor(bb.maxZ + 0.5D) >> 4;
        if (minY < 0 || maxY > 15) {
            return false;
        }
        for (int sx = minX; sx <= maxX; sx++) {
            for (int sz = minZ; sz <= maxZ; sz++) {
                for (int sy = minY; sy <= maxY; sy++) {
                    if (sodium.isEntitySectionVisible(sx, sy, sz)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    public static boolean isTileEntityOccluded(TileEntity te) {
        if (frameBypass || te == null || isKorisShadowPass()) {
            return false;
        }
        ResultSnapshot res = latestResult;
        if (res == null || res.worldEpoch != currentWorldEpoch || res.invalidationEpoch != invalidationEpoch) {
            return false;
        }
        double dx = frameCamX - res.camX;
        double dy = frameCamY - res.camY;
        double dz = frameCamZ - res.camZ;
        if (dx * dx + dy * dy + dz * dz > MAX_STALE_CAM_MOVE_SQ) {
            return false;
        }
        return res.culledTileEntities.contains(te.getPos().toLong());
    }

    public static void invalidateBlockRange(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        CACHE.invalidateBlockRange(minX, minY, minZ, maxX, maxY, maxZ);
        double cx = frameCamX;
        double cy = frameCamY;
        double cz = frameCamZ;
        double dx = cx < minX ? minX - cx : (cx > maxX ? cx - maxX : 0.0D);
        double dy = cy < minY ? minY - cy : (cy > maxY ? cy - maxY : 0.0D);
        double dz = cz < minZ ? minZ - cz : (cz > maxZ ? cz - maxZ : 0.0D);
        if (dx * dx + dy * dy + dz * dz <= MAX_CULL_DIST_SQ) {
            invalidationEpoch++;
            latestResult = null;
        }
    }

    public static void reset() {
        currentWorldEpoch++;
        latestResult = null;
        CACHE.clear();
        synchronized (WORKER_LOCK) {
            pendingJob = null;
        }
        lastPublishNanos = 0L;
        frameBypass = true;
    }

    private static void processJob(JobSnapshot job) {
        if (job.worldEpoch != currentWorldEpoch || job.invalidationEpoch != invalidationEpoch) {
            return;
        }
        IntOpenHashSet culledEntities = new IntOpenHashSet();
        for (int i = 0; i < job.entityCount; i++) {
            if (job.worldEpoch != currentWorldEpoch || job.invalidationEpoch != invalidationEpoch) {
                return;
            }
            int off = i * 6;
            if (!VoxelRayTracer.isBoxVisible(job.camX, job.camY, job.camZ,
                    job.entityBoxes[off], job.entityBoxes[off + 1], job.entityBoxes[off + 2],
                    job.entityBoxes[off + 3], job.entityBoxes[off + 4], job.entityBoxes[off + 5],
                    CACHE)) {
                culledEntities.add(job.entityIds[i]);
            }
        }
        LongOpenHashSet culledTEs = new LongOpenHashSet();
        for (int i = 0; i < job.teCount; i++) {
            if (job.worldEpoch != currentWorldEpoch || job.invalidationEpoch != invalidationEpoch) {
                return;
            }
            int off = i * 6;
            if (!VoxelRayTracer.isBoxVisible(job.camX, job.camY, job.camZ,
                    job.teBoxes[off], job.teBoxes[off + 1], job.teBoxes[off + 2],
                    job.teBoxes[off + 3], job.teBoxes[off + 4], job.teBoxes[off + 5],
                    CACHE)) {
                culledTEs.add(job.tePositions[i]);
            }
        }
        if (job.worldEpoch == currentWorldEpoch && job.invalidationEpoch == invalidationEpoch) {
            latestResult = new ResultSnapshot(job.worldEpoch, job.invalidationEpoch, job.camX, job.camY, job.camZ, culledEntities, culledTEs);
        }
    }

    private static final class Worker implements Runnable {
        @Override
        public void run() {
            while (true) {
                JobSnapshot job;
                synchronized (WORKER_LOCK) {
                    while (pendingJob == null) {
                        try {
                            WORKER_LOCK.wait(250L);
                        } catch (InterruptedException ignored) {
                            return;
                        }
                    }
                    job = pendingJob;
                    pendingJob = null;
                    workerBusy = true;
                }
                try {
                    processJob(job);
                } catch (Throwable ignored) {
                    // Fail open on unexpected worker errors
                } finally {
                    synchronized (WORKER_LOCK) {
                        workerBusy = false;
                    }
                }
            }
        }
    }

    private static final class JobSnapshot {
        final long worldEpoch;
        final long invalidationEpoch;
        final double camX;
        final double camY;
        final double camZ;
        final int[] entityIds;
        final double[] entityBoxes;
        final int entityCount;
        final long[] tePositions;
        final double[] teBoxes;
        final int teCount;

        JobSnapshot(long worldEpoch, long invalidationEpoch, double camX, double camY, double camZ,
                    int[] entityIds, double[] entityBoxes, int entityCount,
                    long[] tePositions, double[] teBoxes, int teCount) {
            this.worldEpoch = worldEpoch;
            this.invalidationEpoch = invalidationEpoch;
            this.camX = camX;
            this.camY = camY;
            this.camZ = camZ;
            this.entityIds = entityIds;
            this.entityBoxes = entityBoxes;
            this.entityCount = entityCount;
            this.tePositions = tePositions;
            this.teBoxes = teBoxes;
            this.teCount = teCount;
        }
    }

    private static final class ResultSnapshot {
        final long worldEpoch;
        final long invalidationEpoch;
        final double camX;
        final double camY;
        final double camZ;
        final IntOpenHashSet culledEntities;
        final LongOpenHashSet culledTileEntities;

        ResultSnapshot(long worldEpoch, long invalidationEpoch, double camX, double camY, double camZ,
                       IntOpenHashSet culledEntities, LongOpenHashSet culledTileEntities) {
            this.worldEpoch = worldEpoch;
            this.invalidationEpoch = invalidationEpoch;
            this.camX = camX;
            this.camY = camY;
            this.camZ = camZ;
            this.culledEntities = culledEntities;
            this.culledTileEntities = culledTileEntities;
        }
    }
}
