#!/usr/bin/env python3
"""Exercise parity's server tick entry point in Java 8 without launching Minecraft."""
from pathlib import Path
import shutil
import subprocess
import tempfile

DEV = Path(__file__).resolve().parents[1] / 'src/main/java/dev/froyln/liteoptimizer/dev'
MOD = 'dev.froyln.liteoptimizer'
STUBS = {
    'net.minecraft.server.MinecraftServer': '''
        public final net.minecraft.server.management.PlayerList players = new net.minecraft.server.management.PlayerList();
        public final net.minecraft.world.WorldServer world = new net.minecraft.world.WorldServer();
        public final boolean dedicated;
        public int stops;
        public MinecraftServer(boolean dedicated) { this.dedicated = dedicated; }
        public boolean isDedicatedServer() { return dedicated; }
        public void initiateShutdown() {
            assert world.dumps == 1 : "dump must precede shutdown";
            stops++;
        }
        public net.minecraft.server.management.PlayerList getPlayerList() { return players; }
        public net.minecraft.world.WorldServer getWorld(int dimension) {
            assert dimension == 0;
            return world;
        }
        public Commands getCommandManager() { throw new AssertionError("Unexpected teleport"); }
        public static class Commands { public int executeCommand(MinecraftServer sender, String command) { return 0; } }
    ''',
    'net.minecraft.server.management.PlayerList': '''
        public int count;
        public int getCurrentPlayerCount() { return count; }
        public java.util.List<net.minecraft.entity.Entity> getPlayers() { throw new AssertionError("Unexpected teleport"); }
    ''',
    'net.minecraft.server.management.PlayerChunkMapEntry': 'public boolean isSentToPlayers() { return false; }',
    'net.minecraft.world.WorldServer': '''
        public int dumps;
        public final java.util.List<net.minecraft.entity.Entity> loadedEntityList = java.util.Collections.emptyList();
        public final java.util.List<net.minecraft.entity.Entity> playerEntities = java.util.Collections.emptyList();
        public final java.util.Random rand = new java.util.Random();
        public Object getPlayerChunkMap() { throw new AssertionError("Unexpected verbose mode"); }
        public net.minecraft.world.gen.ChunkProviderServer getChunkProvider() { throw new AssertionError("Unexpected verbose mode"); }
    ''',
    'net.minecraft.world.gen.ChunkProviderServer': 'public int getLoadedChunkCount() { return 0; }',
    'net.minecraft.entity.Entity': '''
        public double posX, posY, posZ;
        public float rotationYaw;
        public String getName() { return "player"; }
        public Object getPosition() { return null; }
    ''',
    'net.minecraft.client.Minecraft': '''
        private static final Minecraft INSTANCE = new Minecraft();
        public final java.util.Queue<Runnable> tasks = new java.util.ArrayDeque<>();
        public int stops;
        public static Minecraft getMinecraft() { return INSTANCE; }
        public void addScheduledTask(Runnable action) { tasks.add(action); }
        public void shutdown() { stops++; }
    ''',
    f'{MOD}.config.Config': '''
        public static final Log LOG = new Log();
        public static class Log {
            public void info(String text, Object... args) {}
            public void error(String text, Throwable error) { throw new AssertionError(text, error); }
        }
    ''',
    f'{MOD}.dev.ParityDump': '''
        public static java.io.File run(net.minecraft.world.WorldServer world, String label) {
            assert "stop-check".equals(label) : label;
            world.dumps++;
            return null;
        }
    ''',
}
SOURCES = {
    **{name: f'public class {name.rsplit(".", 1)[-1]} {{ {body} }}' for name, body in STUBS.items()},
    f'{MOD}.mixin.dev.parity.PlayerChunkMapAccessor': '''
        public interface PlayerChunkMapAccessor {
            java.util.List<net.minecraft.server.management.PlayerChunkMapEntry> liteoptimizer$entries();
        }
    ''',
    f'{MOD}.dev.DedicatedCheck': '''
        import net.minecraft.server.MinecraftServer;
        public class DedicatedCheck {
            static void beforeStop(MinecraftServer server) {
                ParityRun.onServerTick(server); // No joined player yet.
                server.players.count = 1;
                ParityRun.onServerTick(server); // Counted tick 0.
                assert server.world.dumps == 0 && server.stops == 0 : "stopped early";
            }
            public static void main(String[] args) throws Exception {
                try {
                    Class.forName("net.minecraft.client.Minecraft", false, DedicatedCheck.class.getClassLoader());
                    throw new AssertionError("Dedicated classpath contains Minecraft client");
                } catch (ClassNotFoundException expected) {}
                MinecraftServer server = new MinecraftServer(true);
                beforeStop(server);
                ParityRun.onServerTick(server); // Counted tick 1: stop boundary.
                assert server.world.dumps == 1 && server.stops == 1 : "missing dedicated stop";
                ParityRun.onServerTick(server);
                assert server.world.dumps == 1 && server.stops == 1 : "repeated dedicated stop";
            }
        }
    ''',
    f'{MOD}.dev.IntegratedCheck': '''
        import net.minecraft.client.Minecraft;
        import net.minecraft.server.MinecraftServer;
        public class IntegratedCheck {
            public static void main(String[] args) {
                MinecraftServer server = new MinecraftServer(false);
                Minecraft client = Minecraft.getMinecraft();
                DedicatedCheck.beforeStop(server);
                assert client.tasks.isEmpty() && client.stops == 0 : "client stopped early";
                ParityRun.onServerTick(server);
                assert server.world.dumps == 1 : "missing integrated dump";
                assert client.tasks.size() == 1 && client.stops == 0 && server.stops == 0 : "stop not deferred to client";
                client.tasks.remove().run();
                ParityRun.onServerTick(server);
                assert client.tasks.isEmpty() && client.stops == 1 && server.stops == 0
                    && server.world.dumps == 1 : "missing or repeated integrated stop";
            }
        }
    ''',
}

with tempfile.TemporaryDirectory(prefix='parity-stop-') as tmp:
    scratch = Path(tmp)
    sources = [DEV / 'ParityRun.java', DEV / 'ParityOptions.java', DEV / 'TracingRandom.java']
    client_shutdown = DEV / 'ClientParityShutdown.java'
    if client_shutdown.exists():
        sources.append(client_shutdown)
    for name, declaration in SOURCES.items():
        path = scratch / (name.replace('.', '/') + '.java')
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(f'package {name.rsplit(".", 1)[0]};\n{declaration}\n', encoding='utf-8')
        sources.append(path)
    integrated = scratch / 'integrated'
    integrated.mkdir()
    subprocess.run(['javac', '-d', integrated, *sources], cwd=scratch, check=True)
    dedicated = scratch / 'dedicated'
    shutil.copytree(integrated, dedicated, ignore=shutil.ignore_patterns(
        'client', 'ClientParityShutdown*.class', 'IntegratedCheck.class'))
    failures = []
    for classes, main in [(dedicated, 'DedicatedCheck'), (integrated, 'IntegratedCheck')]:
        result = subprocess.run([
            'java', '-ea', '-Dliteoptimizer.parity=1', '-Dliteoptimizer.parity.ticks=1',
            '-Dliteoptimizer.parity.label=stop-check', '-cp', classes, f'{MOD}.dev.{main}',
        ], cwd=scratch, capture_output=True, text=True)
        if (result.returncode, result.stdout, result.stderr) == (0, '', ''):
            print(f'{main}: passed (JVM exit 0)')
        else:
            failures.append(f'{main}: JVM exit {result.returncode}, stdout={result.stdout!r}\n{result.stderr}')
    for compiled in (dedicated / MOD.replace('.', '/') / 'dev').glob('ParityRun*.class'):
        if b'net/minecraft/client/' in compiled.read_bytes():
            failures.append(f'{compiled.name}: common bytecode references Minecraft client classes')
    if failures:
        raise SystemExit('\n'.join(failures))
    print('ParityRun bytecode: no Minecraft client references')
