package dev.froyln.liteoptimizer.mixin.render.bad_optimizations;

import java.lang.ref.WeakReference;
import java.util.Arrays;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.init.MobEffects;
import net.minecraft.world.World;
import net.minecraft.world.WorldProvider;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * BadOptimizations-style lightmap caching and upload deduplication: skips the 256-entry math loop
 * when all lighting inputs match the last completed update, and skips {@code glTexSubImage2D} in
 * {@link DynamicTexture#updateDynamicTexture} when {@code lightmapColors} is bit-identical.
 */
@Mixin(EntityRenderer.class)
public abstract class EntityRendererLightmapMixin {
    @Shadow @Final
    private Minecraft mc;

    @Shadow @Final
    private int[] lightmapColors;

    @Shadow
    private boolean lightmapUpdateNeeded;

    @Shadow
    private float torchFlickerX;

    @Shadow
    private float bossColorModifier;

    @Shadow
    private float bossColorModifierPrev;

    @Shadow
    protected abstract float getNightVisionBrightness(EntityLivingBase entity, float partialTicks);

    private int[] liteoptimizer$lastLightmap;
    private boolean liteoptimizer$inputsValid;
    private boolean liteoptimizer$hasPendingInputs;
    private WeakReference<World> liteoptimizer$lastWorld;
    private WeakReference<WorldProvider> liteoptimizer$lastProvider;
    private int liteoptimizer$lastSunBits;
    private int liteoptimizer$lastLightning;
    private int liteoptimizer$lastTorchBits;
    private int liteoptimizer$lastBossBits;
    private int liteoptimizer$lastNightVisionBits;
    private int liteoptimizer$lastGammaBits;
    private boolean liteoptimizer$lastAnaglyph;

    private WeakReference<World> liteoptimizer$pendingWorld;
    private WeakReference<WorldProvider> liteoptimizer$pendingProvider;
    private int liteoptimizer$pendingSunBits;
    private int liteoptimizer$pendingLightning;
    private int liteoptimizer$pendingTorchBits;
    private int liteoptimizer$pendingBossBits;
    private int liteoptimizer$pendingNightVisionBits;
    private int liteoptimizer$pendingGammaBits;
    private boolean liteoptimizer$pendingAnaglyph;

    @Inject(method = "updateLightmap", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$skipUnchangedLightmap(float partialTicks, CallbackInfo ci) {
        if (!this.lightmapUpdateNeeded) {
            return;
        }
        World world = this.mc.world;
        if (world == null) {
            return;
        }
        WorldProvider provider = world.provider;
        int sunBits = Float.floatToRawIntBits(world.getSunBrightness(1.0F));
        int lightning = world.getLastLightningBolt() > 0 ? 1 : 0;
        int torchBits = Float.floatToRawIntBits(this.torchFlickerX);
        float boss = this.bossColorModifier > 0.0F
                ? this.bossColorModifierPrev + (this.bossColorModifier - this.bossColorModifierPrev) * partialTicks
                : 0.0F;
        int bossBits = Float.floatToRawIntBits(boss);
        float nightVision = 0.0F;
        if (this.mc.player != null && this.mc.player.isPotionActive(MobEffects.NIGHT_VISION)) {
            nightVision = this.getNightVisionBrightness(this.mc.player, partialTicks);
        }
        int nightVisionBits = Float.floatToRawIntBits(nightVision);
        int gammaBits = Float.floatToRawIntBits(this.mc.gameSettings.gammaSetting);
        boolean anaglyph = this.mc.gameSettings.anaglyph;

        if (this.liteoptimizer$inputsValid
                && this.liteoptimizer$lastLightmap != null
                && this.liteoptimizer$lastWorld != null
                && this.liteoptimizer$lastWorld.get() == world
                && this.liteoptimizer$lastProvider != null
                && this.liteoptimizer$lastProvider.get() == provider
                && this.liteoptimizer$lastSunBits == sunBits
                && this.liteoptimizer$lastLightning == lightning
                && this.liteoptimizer$lastTorchBits == torchBits
                && this.liteoptimizer$lastBossBits == bossBits
                && this.liteoptimizer$lastNightVisionBits == nightVisionBits
                && this.liteoptimizer$lastGammaBits == gammaBits
                && this.liteoptimizer$lastAnaglyph == anaglyph) {
            this.lightmapUpdateNeeded = false;
            ci.cancel();
            return;
        }

        if (this.liteoptimizer$pendingWorld == null || this.liteoptimizer$pendingWorld.get() != world) {
            this.liteoptimizer$pendingWorld = new WeakReference<World>(world);
        }
        if (this.liteoptimizer$pendingProvider == null || this.liteoptimizer$pendingProvider.get() != provider) {
            this.liteoptimizer$pendingProvider = new WeakReference<WorldProvider>(provider);
        }
        this.liteoptimizer$pendingSunBits = sunBits;
        this.liteoptimizer$pendingLightning = lightning;
        this.liteoptimizer$pendingTorchBits = torchBits;
        this.liteoptimizer$pendingBossBits = bossBits;
        this.liteoptimizer$pendingNightVisionBits = nightVisionBits;
        this.liteoptimizer$pendingGammaBits = gammaBits;
        this.liteoptimizer$pendingAnaglyph = anaglyph;
        this.liteoptimizer$hasPendingInputs = true;
    }

    @Redirect(
        method = "updateLightmap",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/texture/DynamicTexture;updateDynamicTexture()V"
        )
    )
    private void liteoptimizer$uploadLightmapIfChanged(DynamicTexture lightmapTexture) {
        if (this.liteoptimizer$hasPendingInputs) {
            this.liteoptimizer$lastWorld = this.liteoptimizer$pendingWorld;
            this.liteoptimizer$lastProvider = this.liteoptimizer$pendingProvider;
            this.liteoptimizer$lastSunBits = this.liteoptimizer$pendingSunBits;
            this.liteoptimizer$lastLightning = this.liteoptimizer$pendingLightning;
            this.liteoptimizer$lastTorchBits = this.liteoptimizer$pendingTorchBits;
            this.liteoptimizer$lastBossBits = this.liteoptimizer$pendingBossBits;
            this.liteoptimizer$lastNightVisionBits = this.liteoptimizer$pendingNightVisionBits;
            this.liteoptimizer$lastGammaBits = this.liteoptimizer$pendingGammaBits;
            this.liteoptimizer$lastAnaglyph = this.liteoptimizer$pendingAnaglyph;
            this.liteoptimizer$inputsValid = true;
            this.liteoptimizer$hasPendingInputs = false;
        }
        int[] current = this.lightmapColors;
        int[] prev = this.liteoptimizer$lastLightmap;
        if (prev != null && Arrays.equals(prev, current)) {
            return;
        }
        if (prev == null || prev.length != current.length) {
            prev = new int[current.length];
            this.liteoptimizer$lastLightmap = prev;
        }
        System.arraycopy(current, 0, prev, 0, current.length);
        lightmapTexture.updateDynamicTexture();
    }

    @Inject(method = "onResourceManagerReload", at = @At("HEAD"))
    private void liteoptimizer$invalidateLightmapCache(IResourceManager resourceManager, CallbackInfo ci) {
        this.liteoptimizer$lastLightmap = null;
        this.liteoptimizer$inputsValid = false;
        this.liteoptimizer$hasPendingInputs = false;
        this.liteoptimizer$lastWorld = null;
        this.liteoptimizer$lastProvider = null;
        this.liteoptimizer$pendingWorld = null;
        this.liteoptimizer$pendingProvider = null;
    }
}
