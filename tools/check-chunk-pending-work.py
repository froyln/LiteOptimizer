#!/usr/bin/env python3
"""Exercise chunk update completion and stationary-camera sort retries without Minecraft or GL."""
from importlib import import_module
from pathlib import Path
import re
import subprocess
import tempfile


dependencies = import_module('check-dependencies')
java, javac = dependencies.jdk_commands()
fastutil = dependencies.binary_jar('it.unimi.dsi/fastutil/7.1.0')
root = Path(__file__).resolve().parent.parent / 'src/main/java/me/jellysquid/mods/sodium'
chunk = root / 'client/render/chunk'


def source(path):
    return '\n'.join(line for line in path.read_text().splitlines()
                     if not line.startswith(('import ', 'package ')))


def method(code, signature):
    start = code.index(signature)
    brace = code.index('{', start)
    depth, end = 1, brace + 1
    while depth:
        depth += (code[end] == '{') - (code[end] == '}')
        end += 1
    return code[start:end]


manager = source(chunk / 'ChunkRenderManager.java')
world = source(root / 'client/render/SodiumWorldRenderer.java')
mixin = source(root.parents[3] / 'dev/froyln/liteoptimizer/mixin/render/sodium/features/chunk_rendering/MixinWorldRenderer.java')
world_lifecycle = r'''
class ChunkStatusListenerManager {
    WorldLifecycle listener;
    void setListener(WorldLifecycle next) { listener = next; }
}
class WorldClient {
    final ChunkStatusListenerManager provider = new ChunkStatusListenerManager();
    Object getChunkProvider() { return provider; }
}
class ChunkRenderCacheShared {
    static WorldClient current;
    static void createRenderContext(WorldClient world) {
        if (current != null) throw new AssertionError("duplicate context");
        current = world;
    }
    static void destroyRenderContext(WorldClient world) {
        if (world != current) throw new AssertionError("wrong context");
        current = null;
    }
}
class WorldLifecycle {
    WorldClient world;
    Object frustum;
    WorldLifecycle chunkRenderManager, chunkRenderBackend;
    java.util.Set<Object> loadedChunkPositions = new java.util.HashSet<>(), globalBlockEntities = new java.util.HashSet<>();
    boolean fail = true;
    int resources;
    INIT_RENDERER
        chunkRenderBackend = chunkRenderManager = this;
        resources += 2;
        if (fail) throw new IllegalStateException("restore");
    }
    void delete() { resources--; }
    boolean failDestroy;
    void destroy() { resources--; if (failDestroy) throw new IllegalStateException("destroy"); }
    METHODS
    public static void main(String[] args) {
        WorldLifecycle renderer = new WorldLifecycle();
        WorldClient first = new WorldClient();
        try {
            renderer.setWorld(first);
            throw new AssertionError("missing failure");
        } catch (IllegalStateException expected) {
            if (!"restore".equals(expected.getMessage())) throw expected;
        }
        if (renderer.world != null || ChunkRenderCacheShared.current != null || renderer.resources != 0)
            throw new AssertionError("failed world load retained context or resources");
        renderer.fail = false;
        renderer.setWorld(first);
        if (first.provider.listener != renderer) throw new AssertionError("retry failed");
        renderer.fail = true;
        try {
            renderer.reload();
            throw new AssertionError("reload failure swallowed");
        } catch (IllegalStateException expected) {
            if (!"restore".equals(expected.getMessage())) throw expected;
        }
        if (renderer.resources != 0 || renderer.chunkRenderManager != null || renderer.chunkRenderBackend != null)
            throw new AssertionError("failed reload retained resources");
        renderer.fail = false;
        renderer.reload();
        if (renderer.resources != 2 || first.provider.listener != renderer) throw new AssertionError("reload retry");
        renderer.setWorld(null);
        if (first.provider.listener != null) throw new AssertionError("old provider retained renderer");
        if (renderer.resources != 0) throw new AssertionError("shutdown leak");
        renderer.setWorld(first);
        renderer.globalBlockEntities.add(first);
        renderer.frustum = new Object();
        renderer.failDestroy = true;
        try {
            renderer.setWorld(null);
            throw new AssertionError("destroy failure swallowed");
        } catch (IllegalStateException expected) {
            if (!"destroy".equals(expected.getMessage())) throw expected;
        }
        if (renderer.world != null || renderer.chunkRenderManager != null || renderer.chunkRenderBackend != null
                || renderer.frustum != null || !renderer.globalBlockEntities.isEmpty() || renderer.resources != 0 || ChunkRenderCacheShared.current != null)
            throw new AssertionError("failed teardown retained world or resources");
    }
}
'''.replace('INIT_RENDERER', method(world, 'private void initRenderer(').split('RenderDevice device =')[0]).replace('METHODS', '\n'.join(method(world, signature) for signature in (
    'private void releaseRenderer(', 'public void reload(', 'public void setWorld(', 'private void loadWorld(', 'private void unloadWorld(', 'private static void runCleanup(')))

with tempfile.TemporaryDirectory() as tmp:
    path = Path(tmp) / 'WorldLifecycle.java'
    path.write_text(world_lifecycle)
    subprocess.run([javac, str(path)], check=True)
    subprocess.run([java, '-cp', tmp, 'WorldLifecycle'], check=True)

harness = r'''
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import it.unimi.dsi.fastutil.ints.*;
import it.unimi.dsi.fastutil.objects.*;

class ChunkGraphicsState { void delete(Object cmd) {} }
class ChunkRenderBackend<T extends ChunkGraphicsState> {
    Object workerStaging() { return null; }
    final List<Double> sortedAt = new ArrayList<>();
    int uploads;
    Runnable duringUpload = () -> {};
    @SuppressWarnings("unchecked") Class<T> getGraphicsStateType() { return (Class<T>) ChunkGraphicsState.class; }
    ChunkVertexType getVertexType() { return null; }
    void upload(Object cmd, Iterator<ChunkBuildResult<T>> results) {
        duringUpload.run();
        results.forEachRemaining(result -> {
            uploads++;
            if (result.camera != null) sortedAt.add(result.camera.x);
            result.render.setData(ChunkRenderData.PRESENT);
        });
    }
}
class ChunkRenderColumn<T extends ChunkGraphicsState> {}
class ChunkRenderData {
    static final ChunkRenderData ABSENT = new ChunkRenderData(), PRESENT = new ChunkRenderData();
    boolean isEmpty() { return this == ABSENT; }
    Object getOcclusionData() { return null; }
    boolean isTranslucentSortable() { return this == PRESENT; }
    int getTranslucentQuadCount() { return this == PRESENT ? 2 : 0; }
    int getTranslucentPlaneAxis() { return -1; }
    float getTranslucentPlaneCoord() { return 0; }
    List<TextureAtlasSprite> getAnimatedSprites() { return Collections.emptyList(); }
    ChunkRenderBounds getBounds() { return null; }
    int getFacesWithData() { return 0; }
}
class Config { static boolean isActive(Option o) { return false; } }
enum Option { SODIUM_INDEXED_TERRAIN }
class SodiumWorldRenderer {
    ChunkRenderManager<?> chunkRenderManager;
    void onChunkRenderUpdated(int x, int y, int z, ChunkRenderData prev, ChunkRenderData data) {
        if (chunkRenderManager != null) chunkRenderManager.onChunkRenderUpdates(x, y, z, data);
    }
    WORLD_COMPLETE
}
class MixinWorldRenderer {
    final SodiumWorldRenderer renderer;
    MixinWorldRenderer(SodiumWorldRenderer renderer) { this.renderer = renderer; }
    MIXIN_COMPLETE
}
class ChunkRenderManager<T extends ChunkGraphicsState> {
    final ChunkBuilder<T> builder;
    final RenderSlots<T> renders = new RenderSlots<>();
    final ObjectArrayFIFOQueue<ChunkRenderContainer<T>> importantRebuildQueue = new ObjectArrayFIFOQueue<>();
    final ObjectArrayFIFOQueue<ChunkRenderContainer<T>> rebuildQueue = new ObjectArrayFIFOQueue<>();
    final ObjectArrayFIFOQueue<ChunkRenderContainer<T>> sortQueue = new ObjectArrayFIFOQueue<>();
    final ObjectArrayList<ChunkRenderContainer<T>> translucentRenders = new ObjectArrayList<>();
    final boolean translucencySorting = true, alwaysDeferChunkUpdates = false, useFogCulling = false;
    final int translucencyBlockRenderDistance = Integer.MAX_VALUE;
    final double fogRenderCutoff = 0;
    static final long DEFERRED_SCHEDULE_BUDGET_NS = Long.MAX_VALUE / 2;
    static final int HIDDEN_BUILDS_PER_FRAME = 4, HIDDEN_SCAN_PER_FRAME = 512;
    int hiddenScanPos, searches;
    float cameraX, cameraY, cameraZ;
    private float lastCameraTranslucentX, lastCameraTranslucentY, lastCameraTranslucentZ;
    private boolean hasCameraMovedTranslucent;
    boolean dirty;
    final Culler culler = new Culler();
    ChunkRenderManager(ChunkBuilder<T> builder) { this.builder = builder; }
    void addChunkToRenderLists(ChunkRenderContainer<T> render) {}
    void addEntitiesToRenderLists(ChunkRenderContainer<T> render) {}
    boolean isChunkPrioritized(ChunkRenderContainer<T> render) { return true; }
    ChunkRenderContainer<T> getRender(int x, int y, int z) { return null; }
    void updateTranslucentRender(ChunkRenderContainer<T> render, boolean sortable) {}
    MANAGER_METHODS
    void frame(double x) {
        builder.setCameraPosition(x, 0, 0);
        dirty |= x != cameraX;
        updateChunks();
        if (dirty) {
            cameraX = (float) x;
            importantRebuildQueue.clear(); rebuildQueue.clear(); sortQueue.clear();
            searches++;
            iterateChunks(null, 0, false);
            dirty = false;
        }
    }
}
class RenderSlots<T extends ChunkGraphicsState> {
    ChunkRenderContainer<T> render;
    Object[] getElements() { return new Object[] {render}; }
    ChunkRenderContainer<T> get(int id) { return render; }
}
class Culler {
    boolean hidden;
    IntList computeVisible(Vec3d camera, FrustumExtended frustum, int frame, boolean spectator) {
        return hidden ? IntLists.EMPTY_LIST : IntLists.singleton(0);
    }
    IntArrayList getSectionsAroundCamera() { return IntArrayList.wrap(new int[] {0}); }
    boolean isSectionVisible(int x, int y, int z) { return !hidden; }
    void onSectionStateChanged(int x, int y, int z, Object occlusion) {}
}
class TweakerooCompat {
    static boolean immediate;
    static boolean forceChunkBuildsOnMainThread() { return immediate; }
}
class ChunkRenderBounds {}
class ChunkSectionPos { static ChunkSectionPos from(int x, int y, int z) { return new ChunkSectionPos(); } }
class FrustumExtended { boolean fastAabbTest(float... args) { return true; } }
class TextureAtlasSprite {}
class SpriteUtil { static void markSpriteActive(TextureAtlasSprite sprite) {} }
class BlockPos { BlockPos(int x, int y, int z) {} }
class BlockRenderPass { static final int COUNT = 1; int ordinal() { return 0; } }
class BlockRenderPassManager {}
class RenderDevice {
    static final RenderDevice INSTANCE = new RenderDevice();
    Object createCommandList() { return null; }
}
class ChunkVertexType {}
class HFPModelVertexType extends ChunkVertexType {}
class me { static class jellysquid { static class mods { static class sodium { static class client {
    static class render { static class chunk { static class format { static class sfp {
        static class SFPModelVertexType extends ChunkVertexType { long getLayoutEpoch() { return 0; } }
    } } } }
} } } } }
class Minecraft { static Minecraft getMinecraft() { return new Minecraft(); } }
class World {}
class WorldClient extends World {}
class ReportedException extends RuntimeException {}
class MathHelper { static int clamp(int n, int min, int max) { return Math.max(min, Math.min(n, max)); } }
class Vec3d {
    static final Vec3d ZERO = new Vec3d(0, 0, 0);
    final double x, y, z;
    Vec3d(double x, double y, double z) { this.x = x; this.y = y; this.z = z; }
}
class SodiumClientMod {
    static SodiumClientMod options() { return new SodiumClientMod(); }
    final SodiumClientMod advanced = this, performance = this;
    final boolean useCompactVertexFormat = false;
    final int chunkBuilderThreads = Integer.getInteger("workers", 1);
    static Logger logger() { return new Logger(); }
}
class LogManager { static Logger getLogger(String name) { return new Logger(); } }
class Logger { void info(String s, Object... args) {} void error(String s, Throwable ex) {} }
class ChunkRenderCacheLocal { ChunkRenderCacheLocal(Minecraft mc, World world) {} }
class ChunkBuildBuffers {
    static int failAfter;
    void releaseRenderData() {}
    ChunkBuildBuffers(ChunkVertexType type, BlockRenderPassManager passes, Object staging) {
        if (--failAfter == 0) throw new IllegalStateException("worker allocation");
    }
}
class ClonedChunkSectionCache {
    ClonedChunkSectionCache(World world) {} void invalidate(int x, int y, int z) {} void invalidateColumn(int x, int z) {} void cleanup() {}
}
class WorldSlice {
    static ChunkRenderContext prepare(World world, ChunkSectionPos pos, ClonedChunkSectionCache cache) { return null; }
}
class ChunkRenderContext {}
interface CancellationSource { boolean isCancelled(); }
class ChunkBuildResult<T extends ChunkGraphicsState> {
    final ChunkRenderContainer<T> render;
    final long revision, layoutEpoch = 0;
    final Vec3d camera;
    final Object[] passesToUpload = new Object[1];
    ChunkBuildResult(ChunkRenderContainer<T> render, long revision, Vec3d camera) {
        this.render = render; this.revision = revision; this.camera = camera;
    }
}
class ChunkRenderBuildTask<T extends ChunkGraphicsState> {
    static Gate gate;
    final ChunkBuildResult<T> result;
    ChunkRenderBuildTask(ChunkBuildResult<T> result) { this.result = result; }
    ChunkBuildResult<T> performBuild(ChunkRenderCacheLocal cache, ChunkBuildBuffers buffers, CancellationSource job) {
        if (gate != null) gate.enter();
        return result;
    }
    void releaseResources() {}
}
class ChunkRenderEmptyBuildTask<T extends ChunkGraphicsState> extends ChunkRenderBuildTask<T> {
    ChunkRenderEmptyBuildTask(ChunkRenderContainer<T> render, long revision) {
        super(new ChunkBuildResult<>(render, revision, null));
    }
}
class ChunkRenderRebuildTask<T extends ChunkGraphicsState> extends ChunkRenderEmptyBuildTask<T> {
    ChunkRenderRebuildTask(ChunkRenderContainer<T> render, long rev, ChunkRenderContext ctx, BlockPos pos) { super(render, rev); }
    ChunkRenderRebuildTask<T> withCameraPosition(Vec3d pos) { return this; }
}
class ChunkRenderTranslucencySortTask<T extends ChunkGraphicsState> extends ChunkRenderBuildTask<T> {
    ChunkRenderTranslucencySortTask(ChunkRenderContainer<T> render, long rev, BlockPos origin, Vec3d camera) {
        super(new ChunkBuildResult<>(render, rev, camera));
    }
}
class Gate {
    final CountDownLatch entered = new CountDownLatch(1), proceed = new CountDownLatch(1);
    void enter() { entered.countDown(); await(proceed); }
    static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) throw new AssertionError("barrier timed out");
        } catch (InterruptedException e) { throw new AssertionError(e); }
    }
}
class PendingWorkCheck implements AutoCloseable {
    final SodiumWorldRenderer world = new SodiumWorldRenderer();
    final MixinWorldRenderer mixin = new MixinWorldRenderer(world);
    final ChunkRenderBackend<ChunkGraphicsState> backend = new ChunkRenderBackend<>();
    final ChunkBuilder<ChunkGraphicsState> builder = new ChunkBuilder<>(new ChunkVertexType(), backend);
    final ChunkRenderManager<ChunkGraphicsState> manager = new ChunkRenderManager<>(builder);
    final ChunkRenderContainer<ChunkGraphicsState> render = new ChunkRenderContainer<>(backend, world, 0, 0, 0, null);
    final Gate gate = new Gate();
    PendingWorkCheck() {
        world.chunkRenderManager = manager;
        manager.renders.render = render;
        render.setData(ChunkRenderData.PRESENT);
        render.setRebuildForTranslucents(true);
        builder.init(new WorldClient(), new BlockRenderPassManager());
    }
    public void close() {
        gate.proceed.countDown();
        builder.stopWorkers();
        ChunkRenderBuildTask.gate = null;
        TweakerooCompat.immediate = false;
    }
    void complete(boolean expected, String phase) {
        if (mixin.hasNoChunkUpdates() != expected)
            throw new AssertionError(phase + ": terrain completion must be " + expected);
    }
    // The single worker cannot enter this sentinel until all preceding completion callbacks return.
    void afterWorkerHandoff() {
        ChunkBuildResult<ChunkGraphicsState> marker = new ChunkBuildResult<>(render, render.getBuildRevision(), null);
        builder.schedule(new ChunkRenderBuildTask<ChunkGraphicsState>(marker) {
            @Override ChunkBuildResult<ChunkGraphicsState> performBuild(ChunkRenderCacheLocal c, ChunkBuildBuffers b, CancellationSource job) {
                return result;
            }
        }).join();
    }
    void sortRetry() {
        ChunkRenderBuildTask.gate = gate;
        manager.frame(2);
        manager.frame(2);
        Gate.await(gate.entered);
        manager.frame(4);
        gate.proceed.countDown();
        afterWorkerHandoff();
        manager.frame(4); // old sort uploads; graph sees the retry even while stationary
        manager.frame(4); // submit it using the latest camera position
        afterWorkerHandoff();
        manager.frame(4);
        if (!backend.sortedAt.equals(Arrays.asList(2.0, 4.0)))
            throw new AssertionError("expected sort uploads at [2.0, 4.0], got " + backend.sortedAt);
    }
    void inFlight() {
        ChunkRenderBuildTask.gate = gate;
        builder.deferRebuild(render);
        Gate.await(gate.entered);
        complete(false, "in flight, with no remaining queued job");
        gate.proceed.countDown();
        afterWorkerHandoff();
        complete(false, "deferred result published by worker and not uploaded");
        if (!builder.performPendingUploads() || backend.uploads != 1)
            throw new AssertionError("deferred rebuild did not upload exactly once");
    }
    void blocking() {
        builder.scheduleRebuildTaskAsync(render).join();
        afterWorkerHandoff();
        complete(false, "blocking result awaiting render-thread join");
        if (builder.performPendingUploads())
            throw new AssertionError("blocking result entered the deferred upload queue early");
        if (!builder.enqueueFutureUploads() || !builder.performPendingUploads() || backend.uploads != 1)
            throw new AssertionError("blocking result did not upload exactly once after join");
        if (builder.enqueueFutureUploads() || builder.performPendingUploads())
            throw new AssertionError("blocking result retained after upload");
    }
    void queued() {
        manager.rebuildQueue.enqueue(render);
        complete(false, "manager queue before builder submission");
    }
    void upload() {
        TweakerooCompat.immediate = true;
        builder.scheduleRebuildTaskImmediate(render);
        complete(false, "completed mesh awaiting upload");
        backend.duringUpload = () -> complete(false, "inside backend after filtering drains the queue");
        builder.performPendingUploads();
        if (backend.uploads != 1) throw new AssertionError("immediate mesh did not upload exactly once");
        complete(true, "upload drained");
    }
    // Workers that outrun the render thread's uploads must not pile up finished meshes (direct memory).
    void backlog() {
        int submitted = 0;
        while (builder.getSchedulingBudget() > 0 && submitted < 1000) {
            builder.deferRebuild(new ChunkRenderContainer<>(backend, world, 0, 0, 0, null));
            submitted++;
            afterWorkerHandoff();
        }
        if (submitted > 128) throw new AssertionError(submitted + " finished meshes were allowed to wait for upload");
        while (builder.performPendingUploads());
        if (backend.uploads != submitted) throw new AssertionError("uploaded " + backend.uploads + " of " + submitted);
        if (builder.getSchedulingBudget() == 0) throw new AssertionError("scheduling did not resume after uploads");
    }
    // A section behind the camera is built while nothing in view waits, without searching the terrain again.
    void hidden() {
        manager.culler.hidden = true;
        manager.frame(1);
        ChunkRenderContainer<ChunkGraphicsState> behind = new ChunkRenderContainer<>(backend, world, 0, 0, 0, null);
        manager.renders.render = behind;
        behind.scheduleRebuild(false);
        manager.dirty = false;
        int before = manager.searches;
        for (int i = 0; i < 3; i++) {
            manager.frame(1);
            afterWorkerHandoff();
        }
        if (backend.uploads != 1 || behind.isEmpty()) throw new AssertionError("hidden section uploads: " + backend.uploads);
        if (manager.searches != before) throw new AssertionError("building a hidden section searched the terrain again");
        manager.renders.render = null; // unloaded while still listed
        manager.frame(1);
    }
    // Cancelled jobs never run, but still hold section snapshots taken when they were created.
    void cancelledRelease() {
        java.util.concurrent.atomic.AtomicInteger released = new java.util.concurrent.atomic.AtomicInteger();
        ChunkRenderBuildTask.gate = gate;
        builder.deferRebuild(render);
        Gate.await(gate.entered);
        for (int i = 0; i < 2; i++) {
            CompletableFuture<?> job = builder.schedule(new ChunkRenderBuildTask<ChunkGraphicsState>(null) {
                @Override void releaseResources() { released.incrementAndGet(); }
            });
            job.cancel(false);
            if (i == 0) {
                gate.proceed.countDown();
                afterWorkerHandoff();
            }
        }
        builder.stopWorkers();
        if (released.get() != 2) throw new AssertionError("released " + released.get() + " of 2 cancelled jobs");
    }
    void startupFailure() throws Exception {
        for (int slot : new int[] {2, 1}) {
            ChunkBuildBuffers.failAfter = slot;
            try {
                builder.init(new WorldClient(), new BlockRenderPassManager());
                throw new AssertionError("expected allocation failure");
            } catch (IllegalStateException e) {
                if (!"worker allocation".equals(e.getMessage())) throw e;
            }
            for (String name : new String[] {"world", "sectionCache", "threads"}) {
                java.lang.reflect.Field field = ChunkBuilder.class.getDeclaredField(name);
                field.setAccessible(true);
                Object value = field.get(builder);
                if (name.equals("threads") ? !((List<?>) value).isEmpty() : value != null)
                    throw new AssertionError("startup retained " + name);
            }
            for (Thread t : Thread.getAllStackTraces().keySet())
                if (t.getName().startsWith("Chunk Render Task Executor") && t.isAlive())
                    throw new AssertionError("stranded worker");
            builder.init(new WorldClient(), new BlockRenderPassManager());
        }
    }
    void lifecycle() {
        ChunkRenderBuildTask.gate = gate;
        CompletableFuture<ChunkBuildResult<ChunkGraphicsState>> active = builder.scheduleRebuildTaskAsync(render);
        Gate.await(gate.entered);
        CompletableFuture<ChunkBuildResult<ChunkGraphicsState>> queued = builder.schedule(new ChunkRenderBuildTask<>(null));
        queued.cancel(false);
        active.cancel(false);
        complete(false, "cancelled worker still unwinding");
        gate.proceed.countDown();
        builder.init(new WorldClient(), new BlockRenderPassManager());
        complete(true, "after stop and restart with cancelled work");
        builder.scheduleRebuildTaskImmediate(render);
        complete(false, "new work after restart");
        render.delete();
        builder.performPendingUploads();
        if (backend.uploads != 0) throw new AssertionError("deleted section's stale result uploaded");
        complete(true, "stale upload discarded");
    }
    public static void main(String[] args) throws Exception {
        try (PendingWorkCheck check = new PendingWorkCheck()) {
            switch (args[0]) {
                case "sort": check.sortRetry(); break;
                case "in-flight": check.inFlight(); break;
                case "blocking": check.blocking(); break;
                case "queued": check.queued(); break;
                case "upload": check.upload(); break;
                case "hidden": check.hidden(); break;
                case "backlog": check.backlog(); break;
                case "cancelled-release": check.cancelledRelease(); break;
                case "startup": check.startupFailure(); break;
                case "lifecycle": check.lifecycle(); break;
                default: throw new AssertionError(args[0]);
            }
            System.out.println(args[0] + " passed");
        }
    }
}
'''.replace('WORLD_COMPLETE', method(world, 'public boolean isTerrainRenderComplete(')).replace(
    'MIXIN_COMPLETE', method(mixin, 'public boolean hasNoChunkUpdates(')).replace(
    'MANAGER_METHODS', '\n'.join(method(manager, signature) for signature in (
        'private void iterateChunks(', 'private void checkTranslucencyCameraMoved(', 'private void addChunk(',
        'public void updateChunks(', 'public boolean isBuildComplete(',
        'private void buildHiddenSections(', 'public void onChunkRenderUpdates(')))

assert world.count('public void updateChunks(') == 1, 'SodiumWorldRenderer must declare a single public updateChunks method'
assert len(re.findall(r'\bvoid\s+updateChunks\s*\(', world)) == 1, 'SodiumWorldRenderer must not overload updateChunks'
assert 'renderDistanceChunks' in method(world, 'public void updateChunks('), 'updateChunks must read renderDistanceChunks directly'

with tempfile.TemporaryDirectory(prefix='chunk-pending-work-') as temp:
    units = [
        ('PendingWorkCheck.java', harness),
        ('ChunkBuilder.java', 'import java.util.*;\nimport java.util.concurrent.*;\n'
         'import java.util.concurrent.atomic.*;\nimport java.util.function.*;\n'
         'import it.unimi.dsi.fastutil.objects.*;\n' + source(chunk / 'compile/ChunkBuilder.java')),
        ('ChunkRenderContainer.java', 'import java.lang.reflect.Array;\nimport java.util.concurrent.*;\n' + source(chunk / 'ChunkRenderContainer.java')),
        ('DequeDrain.java', 'import java.util.*;\n' + source(root / 'common/util/collections/DequeDrain.java')),
    ]
    for filename, code in units:
        (Path(temp) / filename).write_text(code)
    subprocess.run([javac, '-cp', str(fastutil), '-d', temp, *(str(Path(temp) / name) for name, _ in units)], check=True)
    results = [subprocess.run([java, '-XX:ActiveProcessorCount=2', '-Dworkers=' + ('2' if case == 'startup' else '1'), '-cp', temp + ':' + str(fastutil), 'PendingWorkCheck', case], timeout=15)
               for case in ('sort', 'in-flight', 'blocking', 'queued', 'upload', 'lifecycle', 'startup', 'backlog', 'hidden', 'cancelled-release')]
    raise SystemExit(any(result.returncode for result in results))
