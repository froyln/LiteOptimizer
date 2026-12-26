package dev.froyln.liteoptimizer.mixin.render.fast_sound_cull;

import net.minecraft.client.audio.ISound;
import net.minecraft.client.audio.SoundManager;
import net.minecraft.entity.player.EntityPlayer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.render.SoundDistanceCuller;

/**
 * Skips out-of-range non-streaming linear sounds before UUID generation and OpenAL queueing.
 */
@Mixin(SoundManager.class)
public abstract class SoundManagerCullMixin {
    @Shadow private boolean loaded;
    @Unique private double liteoptimizer$listenerX;
    @Unique private double liteoptimizer$listenerY;
    @Unique private double liteoptimizer$listenerZ;
    @Unique private boolean liteoptimizer$listenerValid;

    @Inject(method = "setListener(Lnet/minecraft/entity/player/EntityPlayer;F)V", at = @At("HEAD"))
    private void liteoptimizer$trackListener(EntityPlayer player, float partialTicks, CallbackInfo ci) {
        if (!this.loaded || player == null) {
            this.liteoptimizer$listenerValid = false;
            return;
        }
        double pt = (double) partialTicks;
        this.liteoptimizer$listenerX = player.prevPosX + (player.posX - player.prevPosX) * pt;
        this.liteoptimizer$listenerY = player.prevPosY + (player.posY - player.prevPosY) * pt + (double) player.getEyeHeight();
        this.liteoptimizer$listenerZ = player.prevPosZ + (player.posZ - player.prevPosZ) * pt;
        this.liteoptimizer$listenerValid = true;
    }

    @Inject(method = "unloadSoundSystem()V", at = @At("HEAD"))
    private void liteoptimizer$clearListener(CallbackInfo ci) {
        this.liteoptimizer$listenerValid = false;
    }

    @Inject(
        method = "playSound(Lnet/minecraft/client/audio/ISound;)V",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/audio/ISound;canRepeat()Z"),
        cancellable = true
    )
    private void liteoptimizer$cullDistantSound(ISound p_sound, CallbackInfo ci) {
        if (SoundDistanceCuller.shouldCull(
                p_sound,
                this.liteoptimizer$listenerX,
                this.liteoptimizer$listenerY,
                this.liteoptimizer$listenerZ,
                this.liteoptimizer$listenerValid)) {
            ci.cancel();
        }
    }
}
