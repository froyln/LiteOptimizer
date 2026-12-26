package dev.froyln.liteoptimizer.mixin.world.starlight;

import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.world.starlight.StarlightEngine;

/**
 * Flushes any queued Starlight updates at the end of every client world tick.
 */
@Mixin(WorldClient.class)
public abstract class WorldClientStarlightMixin {
    @Inject(method = "tick()V", at = @At("RETURN"))
    private void liteoptimizer$flushClientWorldLight(CallbackInfo ci) {
        StarlightEngine.flushWorld((World) (Object) this);
    }
}
