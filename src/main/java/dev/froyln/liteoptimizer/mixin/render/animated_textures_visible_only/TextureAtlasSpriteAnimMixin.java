package dev.froyln.liteoptimizer.mixin.render.animated_textures_visible_only;

import dev.froyln.liteoptimizer.render.texture.IAnimatedSpriteTrackable;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.data.AnimationMetadataSection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Tracks animated sprite visibility flags and marks sprites active whenever UV lookup methods are
 * sampled by entities, fire overlays, portals, particles, or non-Sodium render paths.
 */
@Mixin(TextureAtlasSprite.class)
public abstract class TextureAtlasSpriteAnimMixin implements IAnimatedSpriteTrackable {
    @Shadow
    private AnimationMetadataSection animationMetadata;

    @Unique
    private boolean liteoptimizer$active;

    @Override
    public boolean liteoptimizer$isAnimated() {
        return this.animationMetadata != null;
    }

    @Override
    public void liteoptimizer$markActive() {
        if (this.animationMetadata != null && !this.liteoptimizer$active) {
            this.liteoptimizer$active = true;
        }
    }

    @Override
    public boolean liteoptimizer$consumeActive() {
        if (!this.liteoptimizer$active) {
            return false;
        }
        this.liteoptimizer$active = false;
        return true;
    }

    @Inject(method = {"getMinU", "getInterpolatedU"}, at = @At("HEAD"))
    private void liteoptimizer$markOnUvSample(CallbackInfoReturnable<Float> cir) {
        if (this.animationMetadata != null && !this.liteoptimizer$active) {
            this.liteoptimizer$active = true;
        }
    }
}
