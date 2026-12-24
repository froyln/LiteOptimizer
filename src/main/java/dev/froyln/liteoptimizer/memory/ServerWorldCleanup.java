package dev.froyln.liteoptimizer.memory;

import dev.froyln.liteoptimizer.mixin.memory.server_world_cleanup.CommandBaseAccessor;
import dev.froyln.liteoptimizer.mixin.memory.server_world_cleanup.ServerThreadAccessor;

import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandManager;

/**
 * Helper bridging server world cleanup mixins to accessor interfaces without embedding
 * cross-mixin references in transformed mixin bytecode (which Sponge Mixin 0.7.5 rejects).
 */
public final class ServerWorldCleanup {
    private ServerWorldCleanup() {}

    public static void releaseCommandListener(ICommandManager owner) {
        if (owner == null) return;
        // Ensure CommandBase is loaded and conformed by Mixin before loading CommandBaseAccessor.
        if (CommandBase.class.getName() != null
                && CommandBaseAccessor.liteoptimizer$getCommandListener() == owner) {
            CommandBase.setCommandListener(null);
        }
    }

    public static Thread getServerThread(Object server) {
        return ((ServerThreadAccessor) server).liteoptimizer$getServerThread();
    }
}
