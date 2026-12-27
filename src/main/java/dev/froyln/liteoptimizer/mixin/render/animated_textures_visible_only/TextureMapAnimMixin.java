package dev.froyln.liteoptimizer.mixin.render.animated_textures_visible_only;

import java.util.List;

import dev.froyln.liteoptimizer.render.texture.AnimatedTextureTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Skips {@code updateAnimation()} and lazy-defers {@code bindTexture()} on the block atlas for
 * animated sprites that were not visible or sampled since the previous tick.
 */
@Mixin(TextureMap.class)
public abstract class TextureMapAnimMixin {
    @Shadow
    @Final
    private List<TextureAtlasSprite> listAnimatedSprites;

    @Inject(method = "updateAnimations", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$updateVisibleAnimations(CallbackInfo ci) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null || (Object) this != mc.getTextureMapBlocks() || !AnimatedTextureTracker.shouldFilter()) {
            return;
        }
        TextureMap self = (TextureMap) (Object) this;
        AnimatedTextureTracker.updateFilteredAnimations(self.getGlTextureId(), this.listAnimatedSprites, true);
        ci.cancel();
    }
}
