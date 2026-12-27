package dev.froyln.liteoptimizer.mixin.render.extended_azdo_instancing;

import dev.froyln.liteoptimizer.config.Config;
import dev.froyln.liteoptimizer.config.Option;
import dev.froyln.liteoptimizer.render.instanced.BeaconBeamBatcher;
import dev.froyln.liteoptimizer.render.instanced.InstancedEntityRenderer;
import dev.froyln.liteoptimizer.render.instanced.NameplateBatcher;
import net.minecraft.client.renderer.RenderGlobal;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Brackets {@link NameplateBatcher} around the entity phase (priority 1010 so nameplates flush
 * right after opaque entities, items, and {@code GlStateShadowTracker.endPass}) and brackets
 * vanilla's tile-entity phase when Sodium is disabled so dynamic BEs and beacon beams still batch.
 */
@Mixin(value = RenderGlobal.class, priority = 1010)
public abstract class RenderGlobalTileEntitiesBatchMixin {
    @Inject(
        method = "renderEntities",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/EntityRenderer;enableLightmap()V",
            shift = At.Shift.AFTER
        )
    )
    private void liteoptimizer$beginNameplates(CallbackInfo ci) {
        NameplateBatcher.beginFrame();
    }

    @Inject(
        method = "renderEntities",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/RenderGlobal;isRenderEntityOutlines()Z"
        )
    )
    private void liteoptimizer$flushNameplates(CallbackInfo ci) {
        NameplateBatcher.flush();
    }

    @Inject(
        method = "renderEntities",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/RenderGlobal;preRenderDamagedBlocks()V"
        )
    )
    private void liteoptimizer$flushVanillaTileEntities(CallbackInfo ci) {
        if (!Config.isActive(Option.SODIUM)) {
            if (Config.isActive(Option.INSTANCED_ENTITY_MODELS)) {
                InstancedEntityRenderer.endTileEntities();
            }
            BeaconBeamBatcher.flush();
        }
    }

    @Inject(
        method = "renderEntities",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/RenderGlobal;isRenderEntityOutlines()Z",
            shift = At.Shift.AFTER
        )
    )
    private void liteoptimizer$beginVanillaTileEntities(CallbackInfo ci) {
        if (!Config.isActive(Option.SODIUM)) {
            if (Config.isActive(Option.INSTANCED_ENTITY_MODELS)) {
                InstancedEntityRenderer.beginTileEntities();
            }
            BeaconBeamBatcher.beginPass();
        }
    }
}
