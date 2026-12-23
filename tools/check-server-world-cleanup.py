#!/usr/bin/env python3
"""Exercise shutdown listener ownership across repeated server lifetimes."""
from importlib import import_module
from pathlib import Path
import subprocess
import tempfile

java, javac = import_module('check-dependencies').jdk_commands()
src = Path(__file__).resolve().parents[1] / 'src/main/java/dev/froyln/liteoptimizer/mixin/memory/server_world_cleanup'
stubs = {
    'net.minecraft.server.MinecraftServer': 'public class MinecraftServer {}',
    'net.minecraft.command.ICommandManager': 'public interface ICommandManager {}',
    'net.minecraft.command.ICommandListener': 'public interface ICommandListener {}',
    'net.minecraft.command.CommandBase': """
        public class CommandBase {
            public static ICommandListener commandListener;
            public static void setCommandListener(ICommandListener listener) { commandListener = listener; }
        }
    """,
    'dev.froyln.liteoptimizer.mixin.memory.server_world_cleanup.CommandBaseAccessor': """
        import net.minecraft.command.*;
        public interface CommandBaseAccessor {
            static ICommandListener liteoptimizer$getCommandListener() { return CommandBase.commandListener; }
        }
    """,
    'org.spongepowered.asm.mixin.Mixin': 'public @interface Mixin { Class<?> value(); }',
    'org.spongepowered.asm.mixin.Final': 'public @interface Final {}',
    'org.spongepowered.asm.mixin.Shadow': 'public @interface Shadow {}',
    'org.spongepowered.asm.mixin.injection.Inject': 'public @interface Inject { String method(); At at(); }',
    'org.spongepowered.asm.mixin.injection.At': 'public @interface At { String value(); }',
    'org.spongepowered.asm.mixin.injection.callback.CallbackInfo': 'public class CallbackInfo {}',
    'net.minecraft.server.management.PlayerList': 'public class PlayerList {}',
    'net.minecraft.advancements.PlayerAdvancements': '''
        public class PlayerAdvancements {
            public static final java.util.Set<PlayerAdvancements> listeners = new java.util.HashSet<>();
            public PlayerAdvancements() { listeners.add(this); }
            public void dispose() { listeners.remove(this); }
        }
    ''',
}
fixture = """
import java.util.*;
import java.lang.reflect.*;
import dev.froyln.liteoptimizer.mixin.memory.server_world_cleanup.*;
import net.minecraft.advancements.PlayerAdvancements;
import net.minecraft.command.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
class Check {
    public static void main(String[] args) throws Exception {
        class Manager implements ICommandManager, ICommandListener {}
        Manager owner = new Manager(), replacement = new Manager();
        MinecraftServerMixin server = new MinecraftServerMixin() {
            public ICommandManager getCommandManager() { return owner; }
        };
        Method stop = MinecraftServerMixin.class.getDeclaredMethod("liteoptimizer$releaseCommandListener", CallbackInfo.class);
        stop.setAccessible(true);
        CommandBase.setCommandListener(owner);
        stop.invoke(server, new CallbackInfo());
        if (CommandBase.commandListener != null) throw new AssertionError("server retained");
        CommandBase.setCommandListener(replacement);
        stop.invoke(server, new CallbackInfo());
        if (CommandBase.commandListener != replacement) throw new AssertionError("wrong server cleared");
        Field field = PlayerListMixin.class.getDeclaredField("advancements");
        field.setAccessible(true);
        Method dispose = PlayerListMixin.class.getDeclaredMethod("liteoptimizer$disposeAdvancements", CallbackInfo.class);
        dispose.setAccessible(true);
        PlayerAdvancements other = new PlayerAdvancements();
        for (int cycle = 0; cycle < 100; cycle++) {
            PlayerListMixin list = new PlayerListMixin() {};
            Map<UUID, PlayerAdvancements> players = new HashMap<>();
            field.set(list, players);
            for (int i = 0; i < 4; i++) players.put(new UUID(cycle, i), new PlayerAdvancements());
            dispose.invoke(list, new CallbackInfo());
            dispose.invoke(list, new CallbackInfo());
            if (!PlayerAdvancements.listeners.equals(Collections.singleton(other)))
                throw new AssertionError("shutdown retained listeners or removed an unrelated listener");
        }
    }
}
"""
with tempfile.TemporaryDirectory() as tmp:
    paths = []
    for name, code in stubs.items():
        path = Path(tmp) / (name.replace('.', '/') + '.java')
        path.parent.mkdir(exist_ok=True, parents=True)
        path.write_text('package ' + name.rsplit('.', 1)[0] + '; ' + code)
        paths.append(str(path))
    check = Path(tmp) / 'Check.java'
    check.write_text(fixture)
    subprocess.run([javac, '-d', tmp, *paths, *map(str, src.glob('*Mixin.java')), str(check)], check=True)
    subprocess.run([java, '-cp', tmp, 'Check'], check=True)
