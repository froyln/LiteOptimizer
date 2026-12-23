package dev.froyln.liteoptimizer.mixin.memory.server_world_cleanup;

import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandListener;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(CommandBase.class)
public interface CommandBaseAccessor {
    @Accessor("commandListener")
    static ICommandListener liteoptimizer$getCommandListener() {
        throw new AssertionError("CommandBase accessor was not transformed");
    }
}
