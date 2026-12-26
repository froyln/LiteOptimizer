#!/usr/bin/env python3
"""Run the Java 8 chunk I/O ordering checks against synthetic saves (no launcher)."""
from importlib import import_module
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1] / 'src/main/java/dev/froyln/liteoptimizer'
PKG = 'dev/froyln/liteoptimizer'
MIXINS = PKG + '/mixin/world/chunk_io_optimization'
MC = 'net/minecraft'
STORAGE = MC + '/world/chunk/storage'
ASM = 'org/spongepowered/asm/mixin'

STUBS = {
    MC + '/world/storage/IThreadedFileIO.java': 'package net.minecraft.world.storage; public interface IThreadedFileIO {}',
    MC + '/world/storage/ThreadedFileIOBase.java': 'package net.minecraft.world.storage; public class ThreadedFileIOBase {}',
    PKG + '/boot/BootScheduler.java': '''package dev.froyln.liteoptimizer.boot;
        public class BootScheduler { public static int computeBootWorkerCount(int n) { return 2; } }''',
    PKG + '/config/Config.java': '''package dev.froyln.liteoptimizer.config;
        public class Config { public static final org.apache.logging.log4j.Logger LOG =
            new org.apache.logging.log4j.Logger(); }''',
    'org/apache/logging/log4j/Logger.java': '''package org.apache.logging.log4j;
        import java.util.*;
        public class Logger {
            public static final List<String> events = Collections.synchronizedList(new ArrayList<>());
            public static volatile boolean allowWarn;
            public void error(String message, Throwable error) { events.add(message + ": " + error.getMessage()); }
            public void info(String message, Object value) { events.add(message.replace("{}", value.toString())); }
            public void warn(String message, Object value) {
                if (!allowWarn) throw new AssertionError(message);
                events.add("WARN: " + message.replace("{}", value.toString()));
            }
        }''',
    MC + '/util/math/ChunkPos.java': '''package net.minecraft.util.math;
        public class ChunkPos {
            public final int x, z;
            public ChunkPos(int x, int z) { this.x = x; this.z = z; }
            public int hashCode() { return 31 * x + z; }
            public boolean equals(Object other) { return other instanceof ChunkPos &&
                x == ((ChunkPos) other).x && z == ((ChunkPos) other).z; }
        }''',
    MC + '/nbt/NBTTagCompound.java': '''package net.minecraft.nbt;
        public class NBTTagCompound {
            public NBTTagCompound copy() { return new NBTTagCompound(version); }
            public final int version;
            public NBTTagCompound(int version) { this.version = version; }
        }''',
    MC + '/nbt/CompressedStreamTools.java': '''package net.minecraft.nbt;
        import java.io.*;
        public class CompressedStreamTools {
            public static volatile Runnable beforeWrite;
            public static void write(NBTTagCompound nbt, DataOutput output) throws IOException {
                if (nbt.version == 1 && beforeWrite != null) beforeWrite.run();
                if (nbt.version == -1) throw new IOException("synthetic compression failure");
                output.writeInt(nbt.version);
            }
        }''',
    STORAGE + '/AnvilChunkLoader.java': '''package net.minecraft.world.chunk.storage;
        public class AnvilChunkLoader { public boolean writeNextIO() { throw new AssertionError(); } }''',
    STORAGE + '/RegionFile.java': '''package net.minecraft.world.chunk.storage;
        import java.io.*;
        import java.util.zip.*;
        import dev.froyln.liteoptimizer.mixin.world.chunk_io_optimization.RegionFileInvoker;
        public class RegionFile implements RegionFileInvoker {
            public interface Commit { void write(int x, int z, int version) throws IOException; }
            private final Commit commit;
            public volatile boolean closedWithLock;
            public volatile boolean readWithCacheLock;
            public volatile boolean existsWithCacheLock;
            public RegionFile(Commit commit) { this.commit = commit; }
            public DataInputStream getChunkDataInputStream(int x, int z) {
                if (!Thread.holdsLock(RegionFileCache.class)) throw new AssertionError("unguarded chunk read");
                readWithCacheLock = true;
                return new DataInputStream(new ByteArrayInputStream(new byte[]{1}));
            }
            public boolean isChunkSaved(int x, int z) {
                if (!Thread.holdsLock(RegionFileCache.class)) throw new AssertionError("unguarded chunkExists");
                existsWithCacheLock = true;
                return true;
            }
            public void close() throws IOException {
                if (!Thread.holdsLock(this)) throw new AssertionError("unguarded region close");
                closedWithLock = true;
            }
            public void liteoptimizer$writeChunk(int x, int z, byte[] compressed, int length) {
                try (DataInputStream input = new DataInputStream(new InflaterInputStream(
                         new ByteArrayInputStream(compressed, 0, length)))) {
                    int version = input.readInt();
                    if (input.read() != -1) throw new AssertionError("trailing payload bytes");
                    commit.write(x, z, version);
                } catch (IOException e) { throw new UncheckedIOException(e.getMessage(), e); }
            }
        }''',
    STORAGE + '/RegionFileCache.java': '''package net.minecraft.world.chunk.storage;
        import java.io.*;
        import java.util.zip.*;
        public class RegionFileCache {
            public static RegionFile region;
            public static RegionFile createOrLoadRegionFile(File dir, int x, int z) {
                if (!Thread.holdsLock(RegionFileCache.class)) throw new AssertionError("unguarded lookup");
                return region;
            }
            public static RegionFile getRegionFileIfExists(File dir, int x, int z) {
                if (!Thread.holdsLock(RegionFileCache.class)) throw new AssertionError("unguarded lookup");
                return region;
            }
            public static synchronized void clearRegionFileReferences() { }
            public static DataOutputStream getChunkOutputStream(File dir, int x, int z) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                return new DataOutputStream(new DeflaterOutputStream(bytes)) {
                    @Override public void close() throws IOException {
                        super.close();
                        byte[] payload = bytes.toByteArray();
                        try { region.liteoptimizer$writeChunk(x & 31, z & 31, payload, payload.length); }
                        catch (UncheckedIOException e) { throw e.getCause(); }
                    }
                };
            }
        }''',
    ASM + '/Mixin.java': 'package org.spongepowered.asm.mixin; public @interface Mixin { Class<?>[] value(); }',
    ASM + '/injection/At.java': 'package org.spongepowered.asm.mixin.injection; public @interface At { String value(); String target() default ""; boolean remap() default true; int ordinal() default -1; }',
    ASM + '/injection/Redirect.java': 'package org.spongepowered.asm.mixin.injection; public @interface Redirect { String[] method(); At at(); }',
    ASM + '/injection/Inject.java': '''package org.spongepowered.asm.mixin.injection;
        import java.lang.annotation.*;
        @Retention(RetentionPolicy.RUNTIME)
        public @interface Inject { String method(); At at(); boolean cancellable() default false; }''',
    ASM + '/injection/callback/CallbackInfo.java': 'package org.spongepowered.asm.mixin.injection.callback; public class CallbackInfo {}',
    ASM + '/injection/callback/CallbackInfoReturnable.java': '''package org.spongepowered.asm.mixin.injection.callback;
        public class CallbackInfoReturnable<T> {
            private T result;
            public void setReturnValue(T result) { this.result = result; }
            public T getReturnValue() { return result; }
        }''',
    ASM + '/gen/Invoker.java': 'package org.spongepowered.asm.mixin.gen; public @interface Invoker { String value(); }',
}
for annotation in ('Shadow', 'Final', 'Mutable', 'Overwrite', 'Unique'):
    STUBS[f'{ASM}/{annotation}.java'] = f'''package org.spongepowered.asm.mixin;
        @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
        public @interface {annotation} {{ }}'''

HARNESS = r'''
import java.io.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import dev.froyln.liteoptimizer.mixin.world.chunk_io_optimization.AnvilChunkLoaderIoMixin;
import dev.froyln.liteoptimizer.mixin.world.chunk_io_optimization.RegionFileCacheMixin;
import dev.froyln.liteoptimizer.mixin.world.chunk_io_optimization.ThreadedFileIOBaseMixin;
import dev.froyln.liteoptimizer.world.ChunkIoOptimizer;
import net.minecraft.world.storage.IThreadedFileIO;
import net.minecraft.nbt.*;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.chunk.storage.*;
import org.apache.logging.log4j.Logger;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

public class OrderingCheck {
    private static final File SAVE = new File("synthetic-save"); // The region stub never opens it.
    private static final String FLUSHED = "ThreadedAnvilChunkStorage (synthetic-save): All chunks are saved";
    private static final ChunkPos A = new ChunkPos(1, 0), B = new ChunkPos(2, 0);
    private static final long DEADLINE = TimeUnit.SECONDS.toNanos(5);

    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
    static void await(CountDownLatch latch) {
        try { check(latch.await(5, TimeUnit.SECONDS), "latch timeout"); }
        catch (InterruptedException e) { throw new AssertionError(e); }
    }
    static final class Gate {
        final CountDownLatch reached = new CountDownLatch(1), release = new CountDownLatch(1);
        void pause() { reached.countDown(); await(release); }
        void open() { release.countDown(); }
    }
    static final class Task extends Thread {
        final AtomicReference<Throwable> failure = new AtomicReference<>();
        Task(String name, Runnable work) {
            super(name);
            setDaemon(true);
            setUncaughtExceptionHandler((thread, error) -> failure.set(error));
            this.work = work;
            start();
        }
        final Runnable work;
        public void run() { work.run(); }
        boolean waitsForWriterOrFinished() {
            long deadline = System.nanoTime() + DEADLINE;
            do {
                if (getState() == State.BLOCKED) return true;
                if (!isAlive()) return false;
                Thread.yield();
            } while (System.nanoTime() < deadline);
            throw new AssertionError(getName() + " did not block or finish");
        }
        void finish() {
            try { join(5000); }
            catch (InterruptedException e) { throw new AssertionError(e); }
            check(!isAlive(), getName() + " did not terminate");
            if (failure.get() != null) throw new AssertionError(getName(), failure.get());
        }
    }

    // Apply the Java method bodies to a minimal AnvilChunkLoader model. This does not bind Mixins.
    static final class Loader {
        final Map<ChunkPos, NBTTagCompound> queue = new ConcurrentSkipListMap<>(Comparator.comparingInt(p -> p.x));
        final Set<ChunkPos> claimed = ConcurrentHashMap.newKeySet();
        final List<String> writes = Collections.synchronizedList(new ArrayList<>());
        final Map<Integer, Integer> saved = new ConcurrentHashMap<>();
        static class Job extends AnvilChunkLoaderIoMixin implements IThreadedFileIO {}
        final Job hooks = new Job();
        final Method entry;
        final boolean overwrite;
        Gate commitGate;
        int gatedVersion = 1;
        boolean flushing;

        Loader() throws ReflectiveOperationException {
            Logger.events.clear();
            field("chunksToSave", queue);

            field("chunkSaveLocation", SAVE);
            Method found = null;
            for (Method method : AnvilChunkLoaderIoMixin.class.getDeclaredMethods()) {
                Inject inject = method.getAnnotation(Inject.class);
                if ((inject != null && inject.method().equals("writeNextIO")) ||
                        (method.getName().equals("writeNextIO") && method.isAnnotationPresent(Overwrite.class))) {
                    check(found == null, "ambiguous writeNextIO hook");
                    found = method;
                }
            }
            check(found != null, "missing writeNextIO hook");
            entry = found;
            entry.setAccessible(true);
            overwrite = entry.isAnnotationPresent(Overwrite.class);
            if (overwrite) field("LOGGER", new Logger());
            RegionFileCache.region = new RegionFile((x, z, version) -> {
                if (version == gatedVersion && commitGate != null) commitGate.pause();
                if (version == -2) throw new IOException("synthetic region failure");
                writes.add(x + "=" + version);
                saved.put(x, version);
            });
        }
        void field(String name, Object value) throws ReflectiveOperationException {
            Field field = AnvilChunkLoaderIoMixin.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(hooks, value);
        }
        boolean add(ChunkPos pos, int version, Gate afterAdmissionCheck) {
            boolean accepted = !claimed.contains(pos); // Same check-then-put as vanilla.
            if (afterAdmissionCheck != null) afterAdmissionCheck.pause();
            if (accepted) queue.put(pos, new NBTTagCompound(version));
            return accepted;
        }
        void add(ChunkPos pos, int version) { check(add(pos, version, null), "legal save rejected: " + version); }
        boolean writeNextIO() {
            try {
                if (overwrite) return (Boolean) entry.invoke(hooks);
                CallbackInfoReturnable<Boolean> result = new CallbackInfoReturnable<>();
                entry.invoke(hooks, result);
                if (result.getReturnValue() != null) return result.getReturnValue();
            } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
            // Vanilla fallback for the pre-fix HEAD injection.
            if (queue.isEmpty()) {
                if (flushing) new Logger().info("ThreadedAnvilChunkStorage ({}): All chunks are saved", SAVE.getName());
                return false;
            }
            ChunkPos pos = queue.keySet().iterator().next();
            try {
                claimed.add(pos);
                NBTTagCompound tag = queue.remove(pos);
                if (tag != null) {
                    DataOutputStream output = RegionFileCache.getChunkOutputStream(SAVE, pos.x, pos.z);
                    CompressedStreamTools.write(tag, output);
                    output.close();
                }
            } catch (Exception e) { new Logger().error("Failed to save chunk", e); }
            finally { claimed.remove(pos); }
            return true;
        }
        void setFlushing(boolean value) {
            flushing = value;
            if (overwrite) {
                try { field("flushing", value); }
                catch (ReflectiveOperationException e) { throw new AssertionError(e); }
            }
        }
        void flush() {
            try {
                setFlushing(true);
                while (writeNextIO()) { }
            } finally { setFlushing(false); }
        }
        void workerStep() { check(writeNextIO(), "claimed work returned false"); }
        void expectWrites(String... expected) {
            check(writes.equals(Arrays.asList(expected)), "writes " + writes + ", expected " + Arrays.asList(expected));
        }
        void expectLogs(String... expected) {
            check(Logger.events.equals(Arrays.asList(expected)), "logs " + Logger.events + ", expected " + Arrays.asList(expected));
        }
        void expectDrained() {
            check(!writeNextIO(), "drained loader returned true");
            check(queue.isEmpty() && claimed.isEmpty(), "leftover queued/claimed saves");
        }
    }

    static void flushWaits(boolean batch) throws Exception {
        Loader loader = new Loader();
        Gate commit = loader.commitGate = new Gate();
        loader.add(A, 1);
        if (batch) loader.add(B, 3);
        Task worker = new Task("background writer", loader::workerStep);
        Task flush = null;
        boolean waited;
        try {
            await(commit.reached);
            check(!loader.saved.containsKey(A.x), "paused version already visible");
            flush = new Task("flush", loader::flush);
            waited = flush.waitsForWriterOrFinished();
        } finally {
            commit.open();
            worker.finish();
            if (flush != null) flush.finish();
        }
        loader.expectDrained();
        if (batch) loader.expectWrites("1=1", "2=3"); else loader.expectWrites("1=1");
        loader.expectLogs(FLUSHED);
        check(waited, "flush returned before claimed " + (batch ? "batch" : "single") + " save committed");
    }

    static void cannotOverwriteNewer(boolean batch) throws Exception {
        Loader loader = new Loader();
        Gate commit = loader.commitGate = new Gate(), admission = new Gate();
        loader.add(A, 1);
        if (batch) loader.add(B, 3);
        // A producer can pass the vanilla contains check just before the older save is claimed.
        Task producer = new Task("newer save", () -> check(loader.add(A, 2, admission), "newer save rejected"));
        Task worker = null, flush = null;
        try {
            await(admission.reached);
            worker = new Task("background writer", loader::workerStep);
            await(commit.reached);
            admission.open();
            producer.finish();
            flush = new Task("flush", loader::flush);
            flush.waitsForWriterOrFinished();
        } finally {
            admission.open();
            commit.open();
            producer.finish();
            if (worker != null) worker.finish();
            if (flush != null) flush.finish();
        }
        loader.expectDrained();
        loader.expectLogs(FLUSHED);
        check(loader.saved.get(A.x) == 2, "stale " + (batch ? "batch" : "single") + " save won: " + loader.writes);
        if (batch) loader.expectWrites("1=1", "2=3", "1=2"); else loader.expectWrites("1=1", "1=2");
    }

    static void concurrentSaveAndReload(boolean batch) throws Exception {
        Loader loader = new Loader();
        loader.add(A, 1);
        if (batch) loader.add(B, 3);
        Gate compression = new Gate(), commit = loader.commitGate = new Gate();
        CompressedStreamTools.beforeWrite = compression::pause;
        Method read = AnvilChunkLoaderIoMixin.class.getDeclaredMethod("liteoptimizer$copyPendingSave",
            Map.class, Object.class);
        read.setAccessible(true);
        Task worker = new Task("writer", loader::workerStep);
        Task eviction = null;
        try {
            await(compression.reached);
            NBTTagCompound snapshot = (NBTTagCompound) read.invoke(loader.hooks, loader.queue, A);
            check(snapshot != null && snapshot.version == 1, "reload fell through to stale disk");
            check(snapshot != loader.queue.get(A), "reload shared the compressor's NBT");
            loader.add(A, 2);
            check(((NBTTagCompound) read.invoke(loader.hooks, loader.queue, A)).version == 2,
                "reload missed replacement");
            compression.open();
            await(commit.reached);
            eviction = new Task("cache eviction", () -> {
                synchronized (RegionFileCache.class) {
                    check(loader.saved.containsKey(A.x), "eviction raced the write");
                }
            });
            check(eviction.waitsForWriterOrFinished(), "eviction did not wait for commit");
        } finally {
            CompressedStreamTools.beforeWrite = null;
            compression.open();
            commit.open();
            worker.finish();
            if (eviction != null) eviction.finish();
        }
        loader.flush();
        loader.expectDrained();
        check(loader.saved.get(A.x) == 2, "replacement lost");
        check(read.invoke(loader.hooks, loader.queue, A) == null, "completed save masked disk");
    }

    static void releasesEachPosition() throws Exception {
        Loader loader = new Loader();
        Gate commit = loader.commitGate = new Gate();
        loader.gatedVersion = 3;
        loader.add(A, 1);
        loader.add(B, 3);
        Task worker = new Task("background writer", loader::workerStep);
        boolean admitted;
        try {
            await(commit.reached);
            loader.expectWrites("1=1");
            admitted = loader.add(A, 2, null);
        } finally { commit.open(); worker.finish(); }
        loader.flush();
        loader.expectDrained();
        loader.expectLogs(FLUSHED);
        check(admitted, "completed first position stayed reserved until the entire batch finished");
        loader.expectWrites("1=1", "2=3", "1=2");
    }

    static void failuresReleaseAndContinue() throws Exception {
        Loader loader = new Loader();
        loader.add(A, -2);
        loader.workerStep(); // Single: IOException from close must still release the position.
        loader.add(A, -1);
        loader.add(B, -2);
        ChunkPos c = new ChunkPos(3, 0);
        loader.add(c, 5);
        loader.workerStep(); // Batch: failed compression and region write must not kill the next write.
        loader.expectWrites("3=5");
        loader.add(A, 6);
        loader.add(B, 7);
        loader.flush();
        loader.expectDrained();
        loader.expectWrites("3=5", "1=6", "2=7");
        loader.expectLogs("Failed to save chunk: synthetic region failure", "Failed to save chunk: synthetic compression failure",
            "Failed to save chunk: synthetic region failure", FLUSHED);
    }

    static void queueHandoff() throws Exception {
        Loader loader = new Loader();
        ThreadedFileIOBaseMixin worker = new ThreadedFileIOBaseMixin() {};
        List<IThreadedFileIO> queue = Collections.synchronizedList(new ArrayList<>());
        Field jobs = ThreadedFileIOBaseMixin.class.getDeclaredField("threadedIOQueue");
        Field count = ThreadedFileIOBaseMixin.class.getDeclaredField("writeQueuedCounter");
        Method remove = ThreadedFileIOBaseMixin.class.getDeclaredMethod("liteoptimizer$removeCompleted", List.class, int.class);
        jobs.setAccessible(true);
        count.setAccessible(true);
        remove.setAccessible(true);
        jobs.set(worker, queue);
        worker.queueIO(loader.hooks);
        check(!loader.writeNextIO(), "expected empty loader");
        loader.add(A, 1);
        worker.queueIO(loader.hooks);
        remove.invoke(worker, queue, 0);
        check(queue.size() == 1 && count.getLong(worker) == 2, "lost wakeup or duplicate job");
        loader.workerStep();
        check(!loader.writeNextIO(), "expected drained loader");
        remove.invoke(worker, queue, 0);
        check(queue.isEmpty() && count.getLong(worker) == 2, "empty loader requeued");
        loader.expectWrites("1=1");
    }

    static void batchBoundAndOrder() throws Exception {
        Loader loader = new Loader();
        loader.expectDrained();
        for (int x = 1; x <= 9; ++x) loader.add(new ChunkPos(x, 0), x);
        loader.workerStep();
        loader.expectWrites("1=1", "2=2", "3=3", "4=4", "5=5", "6=6", "7=7", "8=8");
        loader.workerStep();
        loader.expectWrites("1=1", "2=2", "3=3", "4=4", "5=5", "6=6", "7=7", "8=8", "9=9");
        loader.expectDrained();
        loader.expectLogs();
    }

    static void regionCacheLocks() throws Exception {
        RegionFile rf = new RegionFile((x, z, version) -> {});
        RegionFileCache.region = rf;
        Map<File, RegionFile> cache = ChunkIoOptimizer.createLruMap();
        cache.put(new File("r.0.0.mca"), rf);
        ChunkIoOptimizer.evictLeastRecentlyUsed(cache);
        check(cache.isEmpty() && rf.closedWithLock, "LRU eviction did not close RegionFile under its monitor");

        rf.closedWithLock = false;
        Method closeHook = RegionFileCacheMixin.class.getDeclaredMethod("liteoptimizer$closeSynchronized", RegionFile.class);
        closeHook.setAccessible(true);
        closeHook.invoke(null, rf);
        check(rf.closedWithLock, "clearRegionFileReferences redirect did not close RegionFile under its monitor");

        Method readHook = RegionFileCacheMixin.class.getDeclaredMethod(
            "liteoptimizer$readChunkUnderCacheLock", File.class, int.class, int.class, CallbackInfoReturnable.class);
        readHook.setAccessible(true);
        CallbackInfoReturnable<DataInputStream> readCir = new CallbackInfoReturnable<>();
        readHook.invoke(null, SAVE, 1, 2, readCir);
        check(rf.readWithCacheLock && readCir.getReturnValue() != null, "getChunkInputStream did not hold RegionFileCache monitor");

        Method existsHook = RegionFileCacheMixin.class.getDeclaredMethod(
            "liteoptimizer$checkChunkExistsUnderCacheLock", File.class, int.class, int.class, CallbackInfoReturnable.class);
        existsHook.setAccessible(true);
        CallbackInfoReturnable<Boolean> existsCir = new CallbackInfoReturnable<>();
        existsHook.invoke(null, SAVE, 1, 2, existsCir);
        check(rf.existsWithCacheLock && Boolean.TRUE.equals(existsCir.getReturnValue()), "chunkExists did not hold RegionFileCache monitor");
    }

    static void partialWorkerRejection() throws Exception {
        Loader loader = new Loader();
        loader.add(A, 1);
        loader.add(B, 3);
        Field poolField = ChunkIoOptimizer.class.getDeclaredField("ioPool");
        poolField.setAccessible(true);
        ThreadPoolExecutor previousPool = (ThreadPoolExecutor) poolField.get(null);
        AtomicReference<Boolean> firstDone = new AtomicReference<>(false);
        ThreadPoolExecutor rejectingPool = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.SECONDS, new LinkedBlockingQueue<>()) {
            private int count;
            @Override
            public void execute(Runnable command) {
                if (count++ == 0) {
                    super.execute(() -> {
                        try {
                            command.run();
                        } finally {
                            firstDone.set(true);
                        }
                    });
                } else {
                    throw new RejectedExecutionException("synthetic rejection");
                }
            }
        };
        Gate compression = new Gate();
        CompressedStreamTools.beforeWrite = compression::pause;
        Logger.allowWarn = true;
        poolField.set(null, rejectingPool);
        Task writer = null;
        try {
            writer = new Task("writer-reject", loader::workerStep);
            await(compression.reached);
            check(!firstDone.get() && loader.saved.isEmpty(), "accepted worker should still be blocked");
            compression.open();
            writer.finish();
        } finally {
            CompressedStreamTools.beforeWrite = null;
            compression.open();
            if (writer != null) writer.finish();
            poolField.set(null, previousPool);
            Logger.allowWarn = false;
            rejectingPool.shutdownNow();
        }
        check(firstDone.get(), "caller returned before accepted worker finished");
        loader.expectWrites("1=1", "2=3");
        loader.expectDrained();
    }

    interface Test { void run() throws Exception; }
    static int run(String name, Test test) {
        try { test.run(); System.out.println("PASS " + name); return 0; }
        catch (Throwable t) { System.out.println("FAIL " + name + ": " + t.getMessage()); return 1; }
    }
    public static void main(String[] args) {
        check(System.getProperty("java.specification.version").equals("1.8"), "run with Java 8");
        int failures = run("flush waits for single", () -> flushWaits(false))
            + run("flush waits for batch", () -> flushWaits(true))
            + run("single cannot overwrite newer save", () -> cannotOverwriteNewer(false))
            + run("batch cannot overwrite newer save", () -> cannotOverwriteNewer(true))
            + run("single save, reload and eviction", () -> concurrentSaveAndReload(false))
            + run("batch save, reload and eviction", () -> concurrentSaveAndReload(true))
            + run("release each completed batch position", OrderingCheck::releasesEachPosition)
            + run("I/O failure cleanup and recovery", OrderingCheck::failuresReleaseAndContinue)
            + run("queue handoff", OrderingCheck::queueHandoff)
            + run("batch limit, order and termination", OrderingCheck::batchBoundAndOrder)
            + run("RegionFileCache locks", OrderingCheck::regionCacheLocks)
            + run("partial worker rejection", OrderingCheck::partialWorkerRejection);
        System.out.println((12 - failures) + "/12 chunk I/O checks passed");
        if (failures != 0) System.exit(1);
    }
}
'''


def main():
    java, javac = import_module('check-dependencies').jdk_commands()
    with tempfile.TemporaryDirectory(prefix='chunk-io-ordering-') as tmp:
        scratch = Path(tmp)
        sources = []
        for name, source in {**STUBS, 'OrderingCheck.java': HARNESS}.items():
            path = scratch / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(source, encoding='utf-8')
            sources.append(path)
        sources += [ROOT / name for name in (
            'world/ChunkIoOptimizer.java',
            'world/PendingChunkSaves.java',
            'mixin/world/chunk_io_optimization/RegionFileCacheMixin.java',
            'mixin/world/chunk_io_optimization/ThreadedFileIOBaseMixin.java',
            'mixin/world/chunk_io_optimization/AnvilChunkLoaderIoMixin.java',
            'mixin/world/chunk_io_optimization/RegionFileInvoker.java',
        )]
        subprocess.run([javac, '-proc:none', '-d', tmp, *sources], check=True, cwd=tmp, timeout=30)
        return subprocess.run([java, '-cp', tmp, 'OrderingCheck'], cwd=tmp, timeout=45).returncode


if __name__ == '__main__':
    raise SystemExit(main())
