#!/usr/bin/env python3
"""Exercise ParityDump file ownership with real Java 8 writers on Linux."""
from hashlib import sha256
from pathlib import Path
import subprocess
import tempfile

MOD = Path(__file__).resolve().parents[1] / 'src/main/java/dev/froyln/liteoptimizer'
STUBS = {
    'net.minecraft.launchwrapper.Launch': 'public static java.io.File minecraftHome = new java.io.File("game");',
    'dev.froyln.liteoptimizer.config.Config': '''
        public static final Log LOG = new Log();
        public static class Log { public void info(String text, Object... args) {} }
    ''',
    'dev.froyln.liteoptimizer.dev.ParityRun': 'public static final StringBuilder SERIES = new StringBuilder("series\\n");',
    'io.netty.buffer.Unpooled': 'public static Object buffer() { throw new AssertionError(); }',
    'net.minecraft.block.Block': 'public static int getIdFromBlock(Block block) { throw new AssertionError(); }',
    'net.minecraft.entity.Entity': '''
        public int getEntityId() { throw new AssertionError(); }
        public void writeToNBT(net.minecraft.nbt.NBTTagCompound nbt) { throw new AssertionError(); }
    ''',
    'net.minecraft.nbt.NBTTagCompound': '''
        public NBTTagList getTagList(String name, int id) { throw new AssertionError(); }
        public byte getByte(String name) { throw new AssertionError(); }
        public void setTag(String name, NBTTagList tag) { throw new AssertionError(); }
    ''',
    'net.minecraft.nbt.NBTTagList': '''
        public int tagCount() { throw new AssertionError(); }
        public NBTTagCompound getCompoundTagAt(int i) { throw new AssertionError(); }
        public void appendTag(NBTTagCompound tag) { throw new AssertionError(); }
    ''',
    'net.minecraft.network.PacketBuffer': '''
        public PacketBuffer(Object buf) { throw new AssertionError(); }
        public int readableBytes() { throw new AssertionError(); }
        public void readBytes(byte[] bytes) { throw new AssertionError(); }
        public void release() { throw new AssertionError(); }
    ''',
    'net.minecraft.tileentity.TileEntity': '''
        public net.minecraft.nbt.NBTTagCompound writeToNBT(net.minecraft.nbt.NBTTagCompound nbt) { throw new AssertionError(); }
    ''',
    'net.minecraft.util.math.BlockPos': 'public long toLong() { throw new AssertionError(); }',
    'net.minecraft.world.NextTickListEntry': '''
        public net.minecraft.util.math.BlockPos position;
        public long scheduledTime;
        public int priority;
        public net.minecraft.block.Block getBlock() { throw new AssertionError(); }
    ''',
    'net.minecraft.world.chunk.Chunk': '''
        public int x, z;
        public static final net.minecraft.world.chunk.storage.ExtendedBlockStorage NULL_BLOCK_STORAGE = null;
        public net.minecraft.world.chunk.storage.ExtendedBlockStorage[] getBlockStorageArray() { throw new AssertionError(); }
        public java.util.Map<net.minecraft.util.math.BlockPos, net.minecraft.tileentity.TileEntity> getTileEntityMap() { throw new AssertionError(); }
        public java.util.List<net.minecraft.util.ClassInheritanceMultiMap<net.minecraft.entity.Entity>> getEntityLists() { throw new AssertionError(); }
    ''',
    'net.minecraft.world.chunk.storage.ExtendedBlockStorage': '''
        public ExtendedBlockStorage getData() { throw new AssertionError(); }
        public Light getBlockLight() { throw new AssertionError(); }
        public Light getSkyLight() { throw new AssertionError(); }
        public void write(net.minecraft.network.PacketBuffer out) { throw new AssertionError(); }
        public static class Light { public byte[] getData() { throw new AssertionError(); } }
    ''',
    'net.minecraft.world.gen.ChunkProviderServer': '''
        public java.util.List<net.minecraft.world.chunk.Chunk> getLoadedChunks() { return java.util.Collections.emptyList(); }
    ''',
}
SOURCES = {
    **{name: f'public class {name.rsplit(".", 1)[-1]} {{ {body} }}' for name, body in STUBS.items()},
    'net.minecraft.entity.EntityLivingBase': 'public class EntityLivingBase extends Entity {}',
    'net.minecraft.util.ClassInheritanceMultiMap': 'public abstract class ClassInheritanceMultiMap<T> implements Iterable<T> {}',
    'dev.froyln.liteoptimizer.mixin.dev.parity.WorldServerAccessor': '''
        public interface WorldServerAccessor {
            java.util.TreeSet<net.minecraft.world.NextTickListEntry> liteoptimizer$pendingTicks();
        }
    ''',
    'net.minecraft.world.WorldServer': '''
        public class WorldServer implements dev.froyln.liteoptimizer.mixin.dev.parity.WorldServerAccessor {
            public final java.util.Random rand = new java.util.Random(0L);
            public net.minecraft.world.gen.ChunkProviderServer getChunkProvider() { return new net.minecraft.world.gen.ChunkProviderServer(); }
            public java.util.TreeSet<NextTickListEntry> liteoptimizer$pendingTicks() { return new java.util.TreeSet<>(); }
            public long getTotalWorldTime() { return 12; }
            public long getWorldTime() { return 34; }
        }
    ''',
    'dev.froyln.liteoptimizer.dev.ParityLifecycleCheck': '''
        import java.io.IOException;
        import java.nio.file.*;
        import java.util.stream.Stream;
        import net.minecraft.world.WorldServer;

        public class ParityLifecycleCheck {
            private static void closed(Path file) throws IOException {
                Path target = file.toRealPath();
                try (Stream<Path> fds = Files.list(Paths.get("/proc/self/fd"))) {
                    if (fds.anyMatch(fd -> {
                        try { return Files.readSymbolicLink(fd).equals(target); }
                        catch (IOException closed) { return false; }
                    })) throw new AssertionError("Unclosed writer for " + file);
                }
            }

            public static void main(String[] args) throws Exception {
                String mode = args[0];
                WorldServer world = new WorldServer();
                Path parity = Paths.get("game", "parity");
                Files.createDirectories(parity);
                if (mode.equals("open-failure") || mode.equals("close-failure")) {
                    Path main = parity.resolve("failed.txt");
                    Path detail = parity.resolve("failed.detail.txt");
                    if (mode.equals("open-failure")) Files.createDirectory(detail);
                    else Files.createSymbolicLink(main, Paths.get("/dev/full"));
                    try {
                        ParityDump.run(world, "failed");
                        throw new AssertionError("Expected I/O failure: " + mode);
                    } catch (IOException expected) {
                        String expectedError = mode.equals("open-failure") ? "game/parity/failed.detail.txt (Is a directory)" : "No space left on device";
                        if (!expectedError.equals(expected.getMessage())) throw expected;
                    }
                    closed(main);
                    if (mode.equals("close-failure")) closed(detail);
                }
                Path main = parity.resolve("ok.txt");
                if (!ParityDump.run(world, "ok").toPath().equals(main)) throw new AssertionError("Unexpected output path");
                closed(main);
                if (!mode.equals("quiet")) closed(parity.resolve("ok.detail.txt"));
            }
        }
    ''',
}

with tempfile.TemporaryDirectory(prefix='benchmark-lifecycle-') as tmp:
    scratch = Path(tmp)
    sources = []
    for name, declaration in SOURCES.items():
        path = scratch / (name.replace('.', '/') + '.java')
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(f'package {name.rsplit(".", 1)[0]};\n{declaration}\n', encoding='utf-8')
        sources.append(path)
    classes = scratch / 'classes'
    classes.mkdir()
    subprocess.run(['javac', '-d', classes, *sources, MOD / 'dev/ParityDump.java', MOD / 'dev/TracingRandom.java'], check=True)
    failures = []
    ticks = sha256(b'').hexdigest()
    time = '12 34 25214903917'
    total = sha256((ticks + time).encode()).hexdigest()
    expected = f'chunks 0\npendingTicks 0 {ticks}\ntime {time}\ntotal {total}\n'
    for mode in ('quiet', 'verbose', 'open-failure', 'close-failure'):
        run = scratch / mode
        run.mkdir()
        result = subprocess.run([
            'java', *(['-Dliteoptimizer.parity.verbose'] if mode != 'quiet' else []),
            '-cp', classes, 'dev.froyln.liteoptimizer.dev.ParityLifecycleCheck', mode,
        ], cwd=run, capture_output=True, text=True)
        if (result.returncode, result.stdout, result.stderr) != (0, '', ''):
            failures.append(f'{mode} (exit {result.returncode}): {result.stdout!r} {result.stderr!r}')
            continue
        assert not (run / 'parity').exists(), mode
        assert (run / 'game/parity/ok.txt').read_text() == expected, mode
        detail = run / 'game/parity/ok.detail.txt'
        if mode == 'quiet':
            assert not detail.exists()
        else:
            assert detail.read_text() == 'series\n', mode
        if mode == 'open-failure':
            assert (run / 'game/parity/failed.txt').read_text() == ''
        if mode == 'close-failure':
            assert (run / 'game/parity/failed.detail.txt').read_text() == 'series\n'
    if failures:
        raise AssertionError('\n'.join(failures))
print('Parity dump lifecycle checks passed (4 cases)')
