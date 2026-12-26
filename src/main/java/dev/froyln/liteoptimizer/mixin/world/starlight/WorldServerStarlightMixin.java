package dev.froyln.liteoptimizer.mixin.world.starlight;

import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.world.starlight.StarlightEngine;

/**
 * Flushes any queued Starlight updates at the end of every server world tick.
 */
@Mixin(WorldServer.class)
public abstract class WorldServerStarlightMixin {
    @Inject(method = "tick()V", at = @At("RETURN"))
    private void liteoptimizer$flushServerWorldLight(CallbackInfo ci) {
        StarlightEngine.flushWorld((World) (Object) this);
    }
}
