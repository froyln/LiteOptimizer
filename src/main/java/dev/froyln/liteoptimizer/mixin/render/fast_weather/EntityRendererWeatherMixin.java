package dev.froyln.liteoptimizer.mixin.render.fast_weather;

import java.util.Random;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.util.ResourceLocation;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.render.FastWeatherRenderer;

/**
 * Replaces vanilla {@code EntityRenderer.renderRainSnow(float)} with cached weather columns and
 * two batched draws (rain then snow). Runs cleanly inside Koris's {@code koris$drawWeather}
 * call-site redirect with no edits to Koris.
 */
@Mixin(EntityRenderer.class)
public abstract class EntityRendererWeatherMixin {
    @Shadow @Final private static ResourceLocation RAIN_TEXTURES;
    @Shadow @Final private static ResourceLocation SNOW_TEXTURES;
    @Shadow @Final private Minecraft mc;
    @Shadow @Final private Random random;
    @Shadow private int rendererUpdateCount;
    @Shadow @Final private float[] rainXCoords;
    @Shadow @Final private float[] rainYCoords;

    @Shadow public abstract void enableLightmap();
    @Shadow public abstract void disableLightmap();

    @Inject(method = "renderRainSnow(F)V", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$renderFastWeather(float partialTicks, CallbackInfo ci) {
        float rainStrength = this.mc.world.getRainStrength(partialTicks);
        if (rainStrength <= 0.0F) {
            ci.cancel();
            return;
        }
        this.enableLightmap();
        try {
            FastWeatherRenderer.renderRainSnow(
                    this.mc,
                    this.rendererUpdateCount,
                    this.rainXCoords,
                    this.rainYCoords,
                    this.random,
                    RAIN_TEXTURES,
                    SNOW_TEXTURES,
                    partialTicks,
                    rainStrength);
        } finally {
            this.disableLightmap();
        }
        ci.cancel();
    }
}
