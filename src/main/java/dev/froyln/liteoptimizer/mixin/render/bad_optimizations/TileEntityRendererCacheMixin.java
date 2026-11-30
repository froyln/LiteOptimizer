package dev.froyln.liteoptimizer.mixin.render.bad_optimizations;

import java.util.IdentityHashMap;
import java.util.Map;

import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.tileentity.TileEntity;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * BadOptimizations-style fast tile-entity renderer lookup: caches {@code Class -> TESR} in an
 * {@link IdentityHashMap} synced with {@link TileEntityRendererDispatcher#renderers}.
 */
@Mixin(TileEntityRendererDispatcher.class)
public abstract class TileEntityRendererCacheMixin {
    @Shadow @Final
    public Map<Class<? extends TileEntity>, TileEntitySpecialRenderer<? extends TileEntity>> renderers;

    private final IdentityHashMap<Class<?>, TileEntitySpecialRenderer<?>> liteoptimizer$fastRenderers =
        new IdentityHashMap<Class<?>, TileEntitySpecialRenderer<?>>(32);
    private int liteoptimizer$lastSize = -1;

    @Inject(method = "getRenderer(Ljava/lang/Class;)Lnet/minecraft/client/renderer/tileentity/TileEntitySpecialRenderer;", at = @At("HEAD"), cancellable = true)
    private <T extends TileEntity> void liteoptimizer$fastLookup(
        Class<? extends TileEntity> teClass,
        CallbackInfoReturnable<TileEntitySpecialRenderer<T>> cir
    ) {
        int size = this.renderers.size();
        if (size != this.liteoptimizer$lastSize) {
            this.liteoptimizer$fastRenderers.clear();
            this.liteoptimizer$fastRenderers.putAll(this.renderers);
            this.liteoptimizer$lastSize = size;
        }
        if (this.liteoptimizer$fastRenderers.containsKey(teClass)) {
            @SuppressWarnings("unchecked")
            TileEntitySpecialRenderer<T> cached = (TileEntitySpecialRenderer<T>) this.liteoptimizer$fastRenderers.get(teClass);
            cir.setReturnValue(cached);
        }
    }
}
