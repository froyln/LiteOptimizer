package dev.froyln.liteoptimizer.mixin.render.bad_optimizations;

import java.util.IdentityHashMap;
import java.util.Map;

import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.entity.Entity;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * BadOptimizations-style fast entity renderer lookup: caches {@code Class -> Render} in an
 * {@link IdentityHashMap} synced with {@link RenderManager#entityRenderMap}.
 */
@Mixin(RenderManager.class)
public abstract class RenderManagerCacheMixin {
    @Shadow @Final
    public Map<Class<? extends Entity>, Render<? extends Entity>> entityRenderMap;

    private final IdentityHashMap<Class<?>, Render<?>> liteoptimizer$fastRenderMap = new IdentityHashMap<Class<?>, Render<?>>(128);
    private int liteoptimizer$lastMapSize = -1;

    @Inject(method = "getEntityClassRenderObject", at = @At("HEAD"), cancellable = true)
    private <T extends Entity> void liteoptimizer$fastLookup(Class<? extends Entity> entityClass, CallbackInfoReturnable<Render<T>> cir) {
        int size = this.entityRenderMap.size();
        if (size != this.liteoptimizer$lastMapSize) {
            this.liteoptimizer$fastRenderMap.clear();
            this.liteoptimizer$fastRenderMap.putAll(this.entityRenderMap);
            this.liteoptimizer$lastMapSize = size;
        }
        @SuppressWarnings("unchecked")
        Render<T> cached = (Render<T>) this.liteoptimizer$fastRenderMap.get(entityClass);
        if (cached != null) {
            cir.setReturnValue(cached);
        }
    }
}
